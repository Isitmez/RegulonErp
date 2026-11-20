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
import com.regulon.settings.domain.*;
import com.regulon.scheduling.domain.*;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import javafx.stage.FileChooser;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.*;
import static com.regulon.desktop.RegulonDesktop.*;
import static com.regulon.desktop.DesktopQueries.all;

/**
 * Functional module screens built entirely on the backend's public application
 * services.
 */
final class ModuleScreens {
    private final RegulonDesktop app;
    private final Backend b;
    private final Session s;
    private final Map<String, Long> productionSelections = new HashMap<>();

    ModuleScreens(RegulonDesktop app) {
        this.app = app;
        b = app.backend();
        s = app.session();
    }

    static String key(String name) {
        return switch (name) {
            case "Products" -> "products";
            case "Material Requirements" -> "requirements";
            case "Purchasing" -> "purchasing";
            case "Cutting" -> "cutting";
            case "Sewing" -> "sewing";
            case "Quality Control" -> "quality";
            case "Costing" -> "costing";
            case "Shipments" -> "shipments";
            case "Reports" -> "reports";
            case "Master Data" -> "definitions";
            case "Administration" -> "management";
            case "Settings" -> "settings";
            default -> throw new IllegalArgumentException("Unknown module");
        };
    }

    void show(String name) {
        switch (name) {
            case "Material Requirements" -> requirements();
            case "Purchasing" -> purchasing();
            case "Cutting" -> cutting();
            case "Sewing" -> sewing();
            case "Quality Control" -> quality();
            case "Costing" -> costing();
            case "Shipments" -> shipments();
            case "Reports" -> reports();
            case "Master Data" -> definitions();
            case "Administration" -> management();
            case "Settings" -> settings();
            default -> throw new IllegalArgumentException("Unknown module");
        }
    }

    private void load(Callable<?> work, Runnable refresh) {
        app.run(work, ignored -> refresh.run());
    }

    private static String operation() {
        return UUID.randomUUID().toString();
    }

    private EntryForm form(String title) {
        return new EntryForm(app.window(), title);
    }

    private void edit(EntryForm form, Consumer<EntryForm.Values> save) {
        form.show().ifPresent(values -> {
            try {
                save.accept(values);
            } catch (RuntimeException invalid) {
                app.showNotice(
                        "Check the fields and selections. Do not use thousands separators; quantities support up to 3 decimal places and amounts up to 2.");
            }
        });
    }

    private Button action(String title, Permission permission, Runnable work) {
        var result = button(title, "primary", work);
        result.setVisible(app.can(permission));
        result.setManaged(app.can(permission));
        return result;
    }

    private <T> Button selected(String title, Permission permission, TableView<T> table, Consumer<T> work) {
        return selected(title, permission, table, ignored -> true, work);
    }

    private <T> Button selected(String title, Permission permission, TableView<T> table, Predicate<T> allowed,
            Consumer<T> work) {
        var result = action(title, permission, () -> work.accept(table.getSelectionModel().getSelectedItem()));
        result.getStyleClass().remove("primary");
        result.getStyleClass().add("secondary");
        result.disableProperty()
                .bind(javafx.beans.binding.Bindings.createBooleanBinding(
                        () -> table.getSelectionModel().getSelectedItem() == null
                                || !allowed.test(table.getSelectionModel().getSelectedItem()),
                        table.getSelectionModel().selectedItemProperty()));
        return result;
    }

    private static FlowPane tools(Node... nodes) {
        return new FlowPane(8, 8, nodes);
    }

    private List<CustomerOrder> orders() {
        return all((limit, offset) -> b.orders().search(s, null, null, null, limit, offset));
    }

    private List<ProductionOrder> productions() {
        return all((limit, offset) -> b.production().list(s, limit, offset));
    }

    private List<Material> materials() {
        return all((limit, offset) -> b.materials().list(s, limit, offset));
    }

    private List<Warehouse> warehouses() {
        return all((limit, offset) -> b.warehouses().list(s, limit, offset));
    }

    private record VariantChoice(Product product, ProductVariant variant) {
        String title() {
            return product.name() + " · " + variant.color() + " / " + variant.size() + " · " + variant.sku();
        }
    }

    private List<VariantChoice> variants() {
        var result = new ArrayList<VariantChoice>();
        for (var product : all((limit, offset) -> b.products().list(s, limit, offset)))
            for (var variant : all((limit, offset) -> b.products().listVariants(s, product.id(), limit, offset)))
                result.add(new VariantChoice(product, variant));
        return List.copyOf(result);
    }

    private static String productionTitle(ProductionOrder order) {
        return order.productionNumber() + " · " + order.quantity() + " units - " + Display.status(order.status());
    }

    private <T> ComboBox<T> picker(List<T> values, Function<T, String> display) {
        var combo = new ComboBox<T>(FXCollections.observableArrayList(values));
        combo.setConverter(converter(display));
        combo.setPromptText("Select…");
        combo.setMaxWidth(Double.MAX_VALUE);
        return combo;
    }

    private void productionScope(String title, String description, BiConsumer<VBox, ProductionOrder> draw) {
        var content = app.page(title, description);
        var body = new VBox(16);
        app.run(this::productions, rows -> {
            var select = picker(rows, ModuleScreens::productionTitle);
            select.setId("module-production");
            content.getChildren().addAll(select, body);
            select.valueProperty().addListener((obs, old, value) -> {
                body.getChildren().clear();
                if (value != null) {
                    productionSelections.put(title, value.id());
                    draw.accept(body, value);
                }
            });
            if (!rows.isEmpty())
                select.getSelectionModel()
                        .select(rows.stream().filter(p -> p.id() == productionSelections.getOrDefault(title, -1L))
                                .findFirst().orElse(rows.getFirst()));
            else
                body.getChildren().add(note("No production orders yet. Create one in Production Planning."));
        });
    }

    private record CreateOrderOptions(List<Customer> customers, String nextNumber) {
    }

    void createOrder() {
        app.run(() -> new CreateOrderOptions(all((limit, offset) -> b.customers().list(s, limit, offset)),
                b.settings().suggestNextNumber(s, DocumentType.CUSTOMER_ORDER)), options -> {
            var f = form("New customer order").text("number", "Order number", options.nextNumber()).pick("customer", "Customer",
                    options.customers(), Customer::name);
            edit(f, data -> {
                String number = data.text("number");
                long customer = data.choice("customer", Customer.class).id();
                app.run(() -> b.orders().create(s, number, customer), order -> app.orderDetail(order.id()));
            });
        });
    }

    void addOrderLine(long order) {
        app.run(this::variants,
                choices -> edit(
                        form("Add product to order").pick("variant", "Product / variant", choices, VariantChoice::title)
                                .text("quantity", "Quantity (units)", "1"),
                        data -> {
                            long variant = data.choice("variant", VariantChoice.class).variant().id(),
                                    quantity = data.whole("quantity");
                            load(() -> b.orders().addLine(s, order, variant, quantity), () -> app.orderDetail(order));
                        }));
    }

    Node orderActions(CustomerOrder order, TableView<DesktopQueries.LineRow> lines) {
        boolean draft = order.status() == OrderStatus.DRAFT;
        var add = action("+ Add product", Permission.MANAGE_ORDERS, () -> addOrderLine(order.id()));
        add.setDisable(!draft);
        var update = selected("Edit quantity", Permission.MANAGE_ORDERS, lines, row -> {
            if (!draft)
                return;
            edit(form("Order quantity").text("quantity", "Quantity (units)", "" + row.line().orderedQuantity()),
                    data -> {
                        long quantity = data.whole("quantity");
                        load(() -> b.orders().updateLine(s, row.line().orderLineId(), quantity),
                                () -> app.orderDetail(order.id()));
                    });
        });
        var remove = selected("Remove line", Permission.MANAGE_ORDERS, lines, row -> {
            if (!draft)
                return;
            load(() -> {
                b.orders().removeLine(s, row.line().orderLineId());
                return true;
            }, () -> app.orderDetail(order.id()));
        });
        var confirm = action("Confirm order", Permission.MANAGE_ORDERS,
                () -> load(() -> b.orders().confirm(s, order.id()), () -> app.orderDetail(order.id())));
        confirm.setDisable(!draft || lines.getItems().isEmpty());
        var setPrice = selected("Set line price", Permission.MANAGE_ORDERS, lines,
                ignored -> order.status() != OrderStatus.CANCELLED, row -> {
                    var currentPricing = row.pricing();
                    String initPrice = currentPricing == null ? "0" : Display.decimalMinor(currentPricing.unitPriceMinor());
                    String initDisc = currentPricing == null ? "0" : Display.decimalMinor(currentPricing.discountBp());
                    String initVat = currentPricing == null ? "20" : Display.decimalMinor(currentPricing.vatBp());
                    edit(form("Sales line pricing - #" + row.line().orderLineId() + " · " + row.line().sku())
                            .text("unitPrice", "Unit sales price (TRY, excl. VAT)", initPrice)
                            .text("discount", "Discount (%)", initDisc)
                            .text("vat", "VAT (%)", initVat),
                            data -> {
                                long unitPriceMinor = data.money("unitPrice");
                                int discountBp = (int) data.money("discount");
                                int vatBp = (int) data.money("vat");
                                load(() -> b.accounting().setOrderLinePricing(s, row.line().orderLineId(),
                                        unitPriceMinor, discountBp, vatBp),
                                        () -> app.orderDetail(order.id()));
                            });
                });
        var cancel = action("Cancel order", Permission.MANAGE_ORDERS,
                () -> load(() -> b.orders().cancel(s, order.id()), () -> app.orderDetail(order.id())));
        cancel.setDisable(!(draft || order.status() == OrderStatus.CONFIRMED));
        for (var control : List.of(add, update, remove, confirm)) {
            control.setVisible(draft && app.can(Permission.MANAGE_ORDERS));
            control.setManaged(control.isVisible());
        }
        setPrice.setVisible(order.status() != OrderStatus.CANCELLED && app.can(Permission.MANAGE_ORDERS));
        setPrice.setManaged(setPrice.isVisible());
        cancel.setVisible((draft || order.status() == OrderStatus.CONFIRMED) && app.can(Permission.MANAGE_ORDERS));
        cancel.setManaged(cancel.isVisible());
        return tools(add, update, remove, setPrice, confirm, cancel);
    }

    private record RequirementData(List<CustomerOrder> orders, List<Warehouse> warehouses, List<Material> materials) {
    }

    private record RequirementLine(OrderLine line, String title, List<BomVersion> versions) {
    }

    private record BomComponentRow(String variantTitle, String bomVersion, Material material, long quantityPerUnit) {
    }

    private record RequirementCalcResult(
            List<MaterialRequirement> requirements,
            Map<Long, Long> openOrdered,
            int existingPoCount) {
    }

    private void requirements() {
        var content = app.page("Material Requirements",
                "Select a BOM version for each order line to compare requirements with available stock, or inspect BOM components.");
        app.run(() -> new RequirementData(orders(), warehouses(), materials()), data -> {
            var names = new HashMap<Long, Material>();
            data.materials().forEach(m -> names.put(m.id(), m));
            var order = picker(data.orders(), o -> "#" + o.id() + " · " + o.orderNumber());
            var warehouse = picker(data.warehouses(), w -> "#" + w.id() + " · " + w.name());
            var selections = new VBox(10);
            var bomComponentsBox = new VBox(12);
            var result = new VBox(12);
            content.getChildren().addAll(
                    new HBox(12, label("Order", "field-label"), order, label("Warehouse", "field-label"), warehouse),
                    selections, bomComponentsBox, result);
            var bomChoices = new LinkedHashMap<Long, ComboBox<BomVersion>>();
            var lineTitles = new LinkedHashMap<Long, String>();
            Runnable refreshComponents = () -> {
                var componentRows = new ArrayList<BomComponentRow>();
                bomChoices.forEach((lineId, combo) -> {
                    var selectedBom = combo.getValue();
                    if (selectedBom != null) {
                        for (var comp : selectedBom.components()) {
                            var mat = names.get(comp.materialId());
                            if (mat != null)
                                componentRows.add(new BomComponentRow(lineTitles.getOrDefault(lineId, "#" + lineId),
                                        "#" + selectedBom.id() + " · " + selectedBom.version(), mat,
                                        comp.quantityPerUnit()));
                        }
                    }
                });
                if (componentRows.isEmpty()) {
                    bomComponentsBox.getChildren().clear();
                } else {
                    bomComponentsBox.getChildren().setAll(panel("Selected BOM components (per unit)",
                            table(componentRows,
                                    col("Order line / Variant", BomComponentRow::variantTitle),
                                    col("BOM version", BomComponentRow::bomVersion),
                                    col("Material", r -> "#" + r.material().id() + " · " + r.material().code() + " - " + r.material().name()),
                                    col("Unit", r -> Display.unit(r.material().unit())),
                                    col("Quantity / unit", r -> Display.quantity(r.quantityPerUnit())))));
                }
            };
            order.valueProperty().addListener((obs, old, selected) -> {
                selections.getChildren().clear();
                bomComponentsBox.getChildren().clear();
                result.getChildren().clear();
                bomChoices.clear();
                lineTitles.clear();
                if (selected == null)
                    return;
                app.run(() -> {
                    var values = new ArrayList<RequirementLine>();
                    for (var line : b.orders().lines(s, selected.id())) {
                        var variant = b.products().getVariant(s, line.variantId());
                        values.add(new RequirementLine(line,
                                b.products().get(s, variant.productId()).name() + " · " + variant.color() + " / "
                                        + variant.size(),
                                all((limit, offset) -> b.boms().list(s, line.variantId(), limit, offset))));
                    }
                    return values;
                }, choices -> {
                    choices.forEach(choice -> {
                        var line = choice.line();
                        var versions = choice.versions();
                        var combo = picker(versions, v -> "#" + v.id() + " · " + v.version());
                        bomChoices.put(line.id(), combo);
                        lineTitles.put(line.id(), choice.title());
                        combo.valueProperty().addListener((o, a, bVal) -> refreshComponents.run());
                        selections.getChildren().add(new HBox(12,
                                label(choice.title() + " · " + line.quantity() + " units", "muted"), combo));
                        if (!versions.isEmpty())
                            combo.getSelectionModel().selectLast();
                    });
                    refreshComponents.run();
                    var calculate = button("Calculate requirements", "primary", () -> {
                        if (warehouse.getValue() == null || bomChoices.isEmpty()
                                || bomChoices.values().stream().anyMatch(c -> c.getValue() == null)) {
                            app.showNotice("Select a warehouse and a BOM for each line.");
                            return;
                        }
                        var selectedBoms = new HashMap<Long, Long>();
                        bomChoices.forEach((line, combo) -> selectedBoms.put(line, combo.getValue().id()));
                        long selectedWarehouse = warehouse.getValue().id();
                        app.run(() -> new RequirementCalcResult(
                                b.requirements().calculate(s, selected.id(), selectedBoms, selectedWarehouse),
                                b.requirements().openPurchaseQuantities(s, selected.id()),
                                b.purchasing().listByCustomerOrder(s, selected.id()).size()),
                                calc -> {
                                    var rows = calc.requirements();
                                    var openOrdered = calc.openOrdered();
                                    var comparisonTable = table(rows,
                                            col("Material", r -> "#" + r.materialId() + " · " + names.get(r.materialId()).name()),
                                            col("Unit", r -> Display.unit(names.get(r.materialId()).unit())),
                                            col("Required", r -> Display.quantity(r.requiredQty())),
                                            col("Available", r -> Display.quantity(r.availableQty())),
                                            col("Shortage", r -> Display.quantity(r.shortageQty())),
                                            col("Ordered (open PO)", r -> Display.quantity(openOrdered.getOrDefault(r.materialId(), 0L))),
                                            col("Net to order", r -> {
                                                long open = openOrdered.getOrDefault(r.materialId(), 0L);
                                                long net = r.shortageQty() > open ? r.shortageQty() - open : 0L;
                                                return Display.quantity(net);
                                            }));
                                    boolean hasShortage = rows.stream().anyMatch(r -> r.shortageQty() > 0);
                                    if (hasShortage && app.can(Permission.MANAGE_PURCHASING)) {
                                        var createPo = action("+ Create purchase order from shortages",
                                                Permission.MANAGE_PURCHASING,
                                                () -> createPurchaseFromShortages(selected, selectedWarehouse,
                                                        selectedBoms, rows, openOrdered, calc.existingPoCount(), names));
                                        result.getChildren().setAll(
                                                panel("Material comparison", tools(createPo), comparisonTable));
                                    } else {
                                        result.getChildren().setAll(panel("Material comparison", comparisonTable));
                                    }
                                });
                    });
                    selections.getChildren().add(calculate);
                    if (choices.isEmpty())
                        selections.getChildren().add(note("No product lines have been added to this order."));
                });
            });
            content.getChildren().add(action("+ New BOM version", Permission.MANAGE_BOM, this::createBom));
            if (!data.warehouses().isEmpty())
                warehouse.getSelectionModel().selectFirst();
            if (!data.orders().isEmpty())
                order.getSelectionModel().selectFirst();
        });
    }

    private record MrpSupplierOptions(List<Supplier> suppliers, String purchasePrefix) {
    }

    private void createPurchaseFromShortages(CustomerOrder order, long warehouseId, Map<Long, Long> selectedBoms,
            List<MaterialRequirement> requirements, Map<Long, Long> openOrdered, int existingPoCount,
            Map<Long, Material> materials) {
        var shortageRows = requirements.stream().filter(r -> r.shortageQty() > 0).toList();
        if (shortageRows.isEmpty()) {
            app.showNotice("No material shortages exist for this order and warehouse.");
            return;
        }
        boolean anyNetRemaining = shortageRows.stream()
                .anyMatch(r -> r.shortageQty() > openOrdered.getOrDefault(r.materialId(), 0L));
        if (!anyNetRemaining) {
            app.showNotice("All material shortages for this order are already covered by active purchase orders.");
            return;
        }
        app.run(() -> new MrpSupplierOptions(
                all((limit, offset) -> b.suppliers().list(s, limit, offset)),
                b.settings().get(s).purchasePrefix()), options -> {
            var suppliers = options.suppliers();
            if (suppliers.isEmpty()) {
                app.showNotice("Create a supplier in Master Data before generating a purchase order.");
                return;
            }
            String suggestedNumber = options.purchasePrefix() + order.orderNumber() + "-" + (existingPoCount + 1);
            if (suggestedNumber.length() > 64) {
                suggestedNumber = suggestedNumber.substring(0, 64);
            }
            var f = form("Create purchase order from MRP - #" + order.id() + " · " + order.orderNumber())
                    .text("number", "Purchase order number", suggestedNumber)
                    .pick("supplier", "Supplier", suppliers, sup -> "#" + sup.id() + " · " + sup.name())
                    .note("Net shortage quantities (after deducting active MRP purchase orders) are pre-filled. Set a material to 0 to order it from a different supplier.");
            for (var req : shortageRows) {
                var mat = materials.get(req.materialId());
                long open = openOrdered.getOrDefault(req.materialId(), 0L);
                long net = req.shortageQty() > open ? req.shortageQty() - open : 0L;
                if (mat.unit() == MaterialUnit.PIECE && net % 1000 != 0) {
                    net = ((net + 999L) / 1000L) * 1000L;
                }
                f.text("m-" + req.materialId(),
                        "#" + mat.id() + " · " + mat.name() + " (" + Display.unit(mat.unit()) + ")",
                        Display.quantity(net));
            }
            edit(f, data -> {
                String number = data.text("number");
                long supplierId = data.choice("supplier", Supplier.class).id();
                var requested = new LinkedHashMap<Long, Long>();
                for (var req : shortageRows) {
                    long qty = data.fixed("m-" + req.materialId());
                    if (qty > 0) {
                        requested.put(req.materialId(), qty);
                    }
                }
                if (requested.isEmpty()) {
                    app.showNotice("Enter a positive quantity for at least one shortage material.");
                    return;
                }
                load(() -> b.requirements().createPurchaseOrder(s, order.id(), selectedBoms, warehouseId, number,
                        supplierId, requested), () -> app.navigate("Purchasing"));
            });
        });
    }

    private record BomData(List<VariantChoice> variants, List<Material> materials) {
    }

    private void createBom() {
        app.run(() -> new BomData(variants(), materials()), choices -> {
            var f = form("New BOM version")
                    .pick("variant", "Product / variant", choices.variants(), VariantChoice::title)
                    .text("version", "Version", "")
                    .note("Enter the quantity required per product unit. Leave unused materials at 0.");
            choices.materials()
                    .forEach(m -> f.text("m-" + m.id(), m.name() + " (" + Display.unit(m.unit()) + ")", "0"));
            edit(f, data -> {
                long variant = data.choice("variant", VariantChoice.class).variant().id();
                String version = data.text("version");
                var input = new ArrayList<BomComponentInput>();
                for (var material : choices.materials()) {
                    long quantity = data.fixed("m-" + material.id());
                    if (quantity > 0)
                        input.add(new BomComponentInput(material.id(), quantity));
                }
                load(() -> b.boms().createVersion(s, variant, version, input),
                        () -> app.navigate("Material Requirements"));
            });
        });
    }

    private record PurchaseRow(PurchaseOrder order, String supplier, MrpPurchaseLink mrpLink) {
    }

    private record PurchaseDetailData(Map<Long, String> names, Map<Long, com.regulon.accounting.domain.LinePricing> pricings) {
    }

    private void purchasing() {
        var content = app.page("Purchasing", "Purchase orders, MRP source order traceability, material lines and warehouse receipts.");
        app.run(() -> {
            var rows = new ArrayList<PurchaseRow>();
            var links = b.purchasing().listMrpLinks(s);
            for (var order : all((limit, offset) -> b.purchasing().list(s, limit, offset))) {
                var sup = b.suppliers().get(s, order.supplierId());
                rows.add(new PurchaseRow(order, "#" + sup.id() + " · " + sup.name(), links.get(order.id())));
            }
            return rows;
        }, rows -> {
            var list = table(rows,
                    col("Purchase order no.", r -> "#" + r.order().id() + " · " + r.order().orderNumber()),
                    col("Supplier", PurchaseRow::supplier),
                    col("Source order (MRP)", r -> r.mrpLink() == null ? "Manual"
                            : "#" + r.mrpLink().customerOrderId() + " · " + r.mrpLink().customerOrderNumber()),
                    col("Target warehouse", r -> r.mrpLink() == null ? "—"
                            : "#" + r.mrpLink().warehouseId() + " · " + r.mrpLink().warehouseName()),
                    col("Status", r -> Display.status(r.order().status())),
                    col("Line", r -> "" + r.order().lines().size()));
            var detail = new VBox(12);
            list.getSelectionModel().selectedItemProperty().addListener((obs, old, row) -> {
                detail.getChildren().clear();
                if (row == null)
                    return;
                app.run(() -> {
                    var names = new HashMap<Long, String>();
                    for (var line : row.order().lines())
                        names.put(line.materialId(), "#" + line.materialId() + " · " + b.materials().get(s, line.materialId()).name());
                    var pricings = b.accounting().purchaseLinePricings(s, row.order().id());
                    return new PurchaseDetailData(names, pricings);
                }, detailData -> {
                    var names = detailData.names();
                    var pricings = detailData.pricings();
                    var lineTable = table(row.order().lines(),
                            col("Line", l -> "#" + l.id()),
                            col("Material", l -> names.get(l.materialId())),
                            col("Order", l -> Display.quantity(l.quantity())),
                            col("Received", l -> Display.quantity(l.receivedQuantity())),
                            col("Unit price", l -> pricings.containsKey(l.id()) ? Display.money(pricings.get(l.id()).unitPriceMinor()) : "—"),
                            col("Disc.", l -> pricings.containsKey(l.id()) ? Display.percentBp(pricings.get(l.id()).discountBp()) : "—"),
                            col("VAT", l -> pricings.containsKey(l.id()) ? Display.percentBp(pricings.get(l.id()).vatBp()) : "—"),
                            col("Net (TRY)", l -> pricings.containsKey(l.id()) ? Display.money(pricings.get(l.id()).netMinor()) : "—"),
                            col("Total (TRY)", l -> pricings.containsKey(l.id()) ? Display.money(pricings.get(l.id()).totalMinor()) : "—"));
                    boolean draft = row.order().status() == PurchaseStatus.DRAFT;
                    boolean notCancelled = row.order().status() != PurchaseStatus.CANCELLED;
                    var editLine = selected("Edit line quantity", Permission.MANAGE_PURCHASING, lineTable, l -> draft, l -> edit(
                            form("Purchase line quantity - #" + l.id())
                                    .text("quantity", "Quantity (material unit)", Display.quantity(l.quantity())),
                            data -> {
                                long quantity = data.fixed("quantity");
                                load(() -> b.purchasing().updateLine(s, row.order().id(), l.id(), quantity),
                                        () -> app.navigate("Purchasing"));
                            }));
                    var removeLine = selected("Remove line", Permission.MANAGE_PURCHASING, lineTable, l -> draft, l -> load(() -> {
                        b.purchasing().removeLine(s, row.order().id(), l.id());
                        return true;
                    }, () -> app.navigate("Purchasing")));
                    var setLinePrice = selected("Set line price", Permission.MANAGE_PURCHASING, lineTable, l -> notCancelled, l -> {
                        var currentPricing = pricings.get(l.id());
                        String initPrice = currentPricing == null ? "0" : Display.decimalMinor(currentPricing.unitPriceMinor());
                        String initDisc = currentPricing == null ? "0" : Display.decimalMinor(currentPricing.discountBp());
                        String initVat = currentPricing == null ? "20" : Display.decimalMinor(currentPricing.vatBp());
                        edit(form("Purchase line pricing - #" + l.id() + " · " + names.get(l.materialId()))
                                .text("unitPrice", "Unit purchase price per base unit (TRY, excl. VAT)", initPrice)
                                .text("discount", "Discount (%)", initDisc)
                                .text("vat", "VAT (%)", initVat),
                                data -> {
                                    long unitPriceMinor = data.money("unitPrice");
                                    int discountBp = (int) data.money("discount");
                                    int vatBp = (int) data.money("vat");
                                    load(() -> b.accounting().setPurchaseLinePricing(s, l.id(), unitPriceMinor, discountBp, vatBp),
                                            () -> app.navigate("Purchasing"));
                                });
                    });
                    for (var control : List.of(editLine, removeLine)) {
                        control.setVisible(draft && app.can(Permission.MANAGE_PURCHASING));
                        control.setManaged(control.isVisible());
                    }
                    setLinePrice.setVisible(notCancelled && app.can(Permission.MANAGE_PURCHASING));
                    setLinePrice.setManaged(setLinePrice.isVisible());
                    var panelBox = notCancelled && app.can(Permission.MANAGE_PURCHASING)
                            ? panel("Material lines", tools(editLine, removeLine, setLinePrice), lineTable)
                            : panel("Material lines", lineTable);
                    detail.getChildren().setAll(panelBox);
                });
            });
            content.getChildren().addAll(
                    tools(action("+ Create purchase order", Permission.MANAGE_PURCHASING, this::createPurchase),
                            selected("Add line", Permission.MANAGE_PURCHASING, list,
                                    r -> r.order().status() == PurchaseStatus.DRAFT, r -> addPurchaseLine(r.order())),
                            selected("Place order", Permission.MANAGE_PURCHASING, list,
                                    r -> r.order().status() == PurchaseStatus.DRAFT && !r.order().lines().isEmpty(),
                                    r -> load(() -> b.purchasing().placeOrder(s, r.order().id()),
                                            () -> app.navigate("Purchasing"))),
                            selected("Receive goods", Permission.MANAGE_PURCHASING, list,
                                    r -> r.order().status() == PurchaseStatus.ORDERED || r.order().status() == PurchaseStatus.PARTIALLY_RECEIVED,
                                    r -> receivePurchase(r.order(), r.mrpLink())),
                            selected("Cancel", Permission.MANAGE_PURCHASING, list,
                                    r -> r.order().status() == PurchaseStatus.DRAFT || r.order().status() == PurchaseStatus.ORDERED,
                                    r -> load(() -> b.purchasing().cancel(s, r.order().id()),
                                            () -> app.navigate("Purchasing")))),
                    panel("Purchase orders", list), detail);
        });
    }

    private record CreatePurchaseOptions(List<Supplier> suppliers, String nextNumber) {
    }

    private void createPurchase() {
        app.run(() -> new CreatePurchaseOptions(all((limit, offset) -> b.suppliers().list(s, limit, offset)),
                b.settings().suggestNextNumber(s, DocumentType.PURCHASE_ORDER)),
                options -> edit(form("Create purchase order").text("number", "Purchase order number", options.nextNumber())
                        .pick("supplier", "Supplier", options.suppliers(), Supplier::name), data -> {
                            String number = data.text("number");
                            long supplier = data.choice("supplier", Supplier.class).id();
                            load(() -> b.purchasing().create(s, number, supplier), () -> app.navigate("Purchasing"));
                        }));
    }

    private void addPurchaseLine(PurchaseOrder order) {
        app.run(this::materials,
                materials -> edit(form("Add material to purchase order")
                        .pick("material", "Material", materials, m -> m.name() + " · " + Display.unit(m.unit()))
                        .text("quantity", "Quantity (material unit)", "1"), data -> {
                            long material = data.choice("material", Material.class).id(),
                                    quantity = data.fixed("quantity");
                            load(() -> b.purchasing().addLine(s, order.id(), material, quantity),
                                    () -> app.navigate("Purchasing"));
                        }));
    }

    private void receivePurchase(PurchaseOrder order, MrpPurchaseLink mrpLink) {
        app.run(() -> {
            var names = new HashMap<Long, Material>();
            for (var line : order.lines())
                names.put(line.id(), b.materials().get(s, line.materialId()));
            return new ReceiptOptions(warehouses(), names);
        }, options -> {
            Warehouse initialWarehouse = mrpLink == null ? null
                    : options.warehouses().stream().filter(w -> w.id() == mrpLink.warehouseId()).findFirst().orElse(null);
            var f = form("Receive goods - " + order.orderNumber())
                    .pick("warehouse", "Warehouse", options.warehouses(), initialWarehouse, Warehouse::name)
                    .note("Enter the quantity received for each material. Leave unreceived items at 0.");
            for (var line : order.lines()) {
                var material = options.materials().get(line.id());
                f.text("q-" + line.id(), material.name() + " (" + Display.unit(material.unit()) + ")", "0")
                        .text("l-" + line.id(), "Lot code", "").text("r-" + line.id(), "Roll code", "");
            }
            edit(f, data -> {
                long warehouse = data.choice("warehouse", Warehouse.class).id();
                var input = new ArrayList<ReceiptLineInput>();
                for (var line : order.lines()) {
                    long quantity = data.fixed("q-" + line.id());
                    if (quantity > 0)
                        input.add(new ReceiptLineInput(line.id(), data.text("l-" + line.id()),
                                data.text("r-" + line.id()), quantity));
                }
                String key = operation();
                load(() -> b.purchasing().receive(s, order.id(), key, warehouse, input),
                        () -> app.navigate("Purchasing"));
            });
        });
    }

    private record ReceiptOptions(List<Warehouse> warehouses, Map<Long, Material> materials) {
    }

    void receiveStock(Warehouse warehouse) {
        app.run(this::materials,
                options -> edit(form("Warehouse material receipt - " + warehouse.name())
                        .pick("material", "Material", options, m -> m.name() + " · " + Display.unit(m.unit()))
                        .text("lot", "Lot code", "").text("roll", "Roll code", "")
                        .text("quantity", "Quantity (material unit)", "1"), data -> {
                            long material = data.choice("material", Material.class).id(),
                                    quantity = data.fixed("quantity");
                            String lot = data.text("lot"), roll = data.text("roll"), key = operation();
                            load(() -> b.inventory().receipt(s, key, material, warehouse.id(), lot, roll, quantity),
                                    () -> app.navigate("Inventory & Warehouses"));
                        }));
    }

    private record LowStockRow(StockBalance balance, Material material) {
    }

    void checkLowStock(Warehouse warehouse, VBox target) {
        app.run(() -> b.settings().get(s).defaultLowStockThreshold(), defaultThreshold -> {
            edit(form("Low-stock check - " + warehouse.name())
                    .text("threshold", "Available quantity threshold (material base unit)", Display.quantity(defaultThreshold)), data -> {
                        long threshold = data.fixed("threshold");
                        app.run(() -> {
                            var rows = new ArrayList<LowStockRow>();
                            for (var bal : all((l, o) -> b.inventory().lowStock(s, warehouse.id(), threshold, l, o))) {
                                rows.add(new LowStockRow(bal, b.materials().get(s, bal.materialId())));
                            }
                            return rows;
                        }, rows -> {
                            var lowTable = table(rows,
                                    col("Material", r -> "#" + r.material().id() + " · " + r.material().code() + " - " + r.material().name()),
                                    col("Unit", r -> Display.unit(r.material().unit())),
                                    col("On hand", r -> Display.quantity(r.balance().physicalQuantity())),
                                    col("Reserved", r -> Display.quantity(r.balance().reservedQuantity())),
                                    col("Available", r -> Display.quantity(r.balance().availableQuantity())));
                            target.getChildren().setAll(panel("Low-stock materials (≤ " + Display.quantity(threshold) + ")", lowTable));
                        });
                    });
        });
    }

    private record LotsViewData(List<StockLot> lots, Map<Long, Material> materials) {
    }

    private record LotHistoryData(List<StockMovement> movements, List<StockReservation> reservations) {
    }

    void showLots(Warehouse warehouse) {
        var content = app.page("Lots & Rolls", warehouse.name() + " - Recorded material stock, consumption and reservations");
        content.getChildren()
                .add(button("← Back to warehouse balances", "secondary", () -> app.navigate("Inventory & Warehouses")));
        app.run(() -> {
            var lots = all((limit, offset) -> b.inventory().lots(s, warehouse.id(), limit, offset));
            var matMap = new HashMap<Long, Material>();
            for (var m : materials()) matMap.put(m.id(), m);
            return new LotsViewData(lots, matMap);
        }, viewData -> {
            var list = table(viewData.lots(),
                    col("Lot", l -> "#" + l.id() + " · " + l.lotCode()),
                    col("Material", l -> viewData.materials().containsKey(l.materialId())
                            ? "#" + l.materialId() + " · " + viewData.materials().get(l.materialId()).code() + " - " + viewData.materials().get(l.materialId()).name()
                            : "#" + l.materialId()),
                    col("Roll", StockLot::rollCode),
                    col("On hand", l -> Display.quantity(l.physicalQuantity())),
                    col("Reserved", l -> Display.quantity(l.reservedQuantity())),
                    col("Available", l -> Display.quantity(l.availableQuantity())));
            var consumeBtn = selected("Consume stock", Permission.MANAGE_INVENTORY, list,
                    l -> l.availableQuantity() > 0, l -> edit(
                            form("Consume lot stock - #" + l.id() + " · " + l.lotCode())
                                    .note("Available: " + Display.quantity(l.availableQuantity()))
                                    .text("quantity", "Quantity to consume (material unit)", "1"),
                            data -> {
                                long qty = data.fixed("quantity");
                                String key = operation();
                                load(() -> b.inventory().consume(s, key, l.id(), qty), () -> showLots(warehouse));
                            }));
            var reserveBtn = selected("Reserve stock", Permission.RESERVE_MATERIALS, list,
                    l -> l.availableQuantity() > 0, l -> edit(
                            form("Reserve lot stock - #" + l.id() + " · " + l.lotCode())
                                    .note("Available: " + Display.quantity(l.availableQuantity()))
                                    .text("reference", "Reservation reference", "")
                                    .text("quantity", "Quantity to reserve (material unit)", "1"),
                            data -> {
                                String ref = data.text("reference"), key = operation();
                                long qty = data.fixed("quantity");
                                load(() -> b.inventory().reserve(s, key, ref, l.id(), qty), () -> showLots(warehouse));
                            }));
            var history = new VBox(14);
            list.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
                history.getChildren().clear();
                if (selected != null)
                    app.run(() -> {
                        var movements = all((limit, offset) -> b.inventory().history(s, selected.id(), limit, offset));
                        var seen = new LinkedHashSet<Long>();
                        for (var m : movements) if (m.reservationId() != null) seen.add(m.reservationId());
                        var reservations = new ArrayList<StockReservation>();
                        for (long resId : seen) reservations.add(b.inventory().getReservation(s, resId));
                        return new LotHistoryData(movements, reservations);
                    }, lotData -> {
                        var resTable = table(lotData.reservations(),
                                col("Reservation", r -> "#" + r.id() + " · " + r.reference()),
                                col("Reserved", r -> Display.quantity(r.quantity())),
                                col("Remaining", r -> Display.quantity(r.remainingQuantity())),
                                col("Status", StockReservation::status),
                                col("Created (UTC+3)", r -> Display.time(r.createdAt())));
                        var releaseBtn = selected("Release reservation", Permission.RESERVE_MATERIALS, resTable,
                                r -> "ACTIVE".equals(r.status()) && r.remainingQuantity() > 0, r -> edit(
                                        form("Release reservation - #" + r.id() + " · " + r.reference())
                                                .text("quantity", "Quantity to release", Display.quantity(r.remainingQuantity())),
                                        data -> {
                                            long qty = data.fixed("quantity");
                                            String key = operation();
                                            load(() -> b.inventory().release(s, key, r.id(), qty), () -> showLots(warehouse));
                                        }));
                        var consumeResBtn = selected("Consume reserved", Permission.MANAGE_INVENTORY, resTable,
                                r -> "ACTIVE".equals(r.status()) && r.remainingQuantity() > 0, r -> edit(
                                        form("Consume reserved stock - #" + r.id() + " · " + r.reference())
                                                .text("quantity", "Quantity to consume", Display.quantity(r.remainingQuantity())),
                                        data -> {
                                            long qty = data.fixed("quantity");
                                            String key = operation();
                                            load(() -> b.inventory().consumeReserved(s, key, r.id(), qty), () -> showLots(warehouse));
                                        }));
                        var movTable = table(lotData.movements(),
                                col("Movement", r -> Display.stockKind(r.kind())),
                                col("Quantity", r -> Display.quantity(r.quantity())),
                                col("Reservation", r -> r.reservationId() == null ? "—" : "#" + r.reservationId()),
                                col("Time (UTC+3)", r -> Display.time(r.occurredAt())));
                        history.getChildren().setAll(
                                panel("Lot reservations", tools(releaseBtn, consumeResBtn), resTable),
                                panel("Lot movements", movTable));
                    });
            });
            content.getChildren().addAll(tools(consumeBtn, reserveBtn), panel("Recorded lots", list), history);
        });
    }

    Node productionActions(TableView<DesktopQueries.ProductionRow> list) {
        return tools(action("+ Plan production", Permission.MANAGE_PRODUCTION, this::createProduction),
                action("Auto-schedule active orders", Permission.MANAGE_PRODUCTION,
                        () -> load(() -> b.scheduling().autoScheduleActiveOrders(s, LocalDate.now()),
                                () -> app.navigate("Production Planning"))),
                action("Configure work center capacities", Permission.MANAGE_PRODUCTION,
                        this::configureWorkCenterCapacities),
                action("Configure workshop capacity", Permission.MANAGE_PRODUCTION,
                        this::configureSupplierCapacity),
                selected("Start production", Permission.MANAGE_PRODUCTION, list,
                        row -> row.order().status() == ProductionStatus.PLANNED,
                        row -> load(() -> b.production().start(s, row.order().id()),
                                () -> app.navigate("Production Planning"))),
                selected("Cancel plan", Permission.MANAGE_PRODUCTION, list,
                        row -> row.order().status() == ProductionStatus.PLANNED,
                        row -> load(() -> b.production().cancel(s, row.order().id()),
                                () -> app.navigate("Production Planning"))));
    }

    private record PlanChoice(CustomerOrder order, OrderLine line, BomVersion bom, String sku) {
        String title() {
            return order.orderNumber() + " · " + sku + " - BOM " + bom.version();
        }
    }

    private record CreateProductionOptions(List<PlanChoice> choices, String nextNumber, LocalDate suggestedStart, LocalDate suggestedEnd) {
    }

    private void createProduction() {
        app.run(() -> {
            var options = new ArrayList<PlanChoice>();
            for (var order : orders())
                if (order.status() == OrderStatus.CONFIRMED || order.status() == OrderStatus.IN_PRODUCTION
                        || order.status() == OrderStatus.PARTIALLY_FULFILLED)
                    for (var line : b.orders().lines(s, order.id()))
                        for (var bom : all((limit, offset) -> b.boms().list(s, line.variantId(), limit, offset)))
                            options.add(new PlanChoice(order, line, bom,
                                     b.products().getVariant(s, line.variantId()).sku()));
            long sampleQty = options.isEmpty() ? 100L : Math.max(1L, options.getFirst().line().quantity());
            var dates = b.scheduling().suggestNewProductionDates(s, sampleQty, LocalDate.now());
            return new CreateProductionOptions(options, b.settings().suggestNextNumber(s, DocumentType.PRODUCTION_ORDER),
                    dates[0], dates[1]);
        }, options -> edit(form("Plan production").text("number", "Production order no.", options.nextNumber())
                .pick("source", "Order / product / BOM", options.choices(), PlanChoice::title)
                .text("quantity", "Planned (units)", "1").date("start", "Start (capacity-suggested)", options.suggestedStart())
                .date("end", "End (capacity-suggested)", options.suggestedEnd()), data -> {
                    var source = data.choice("source", PlanChoice.class);
                    String number = data.text("number");
                    long quantity = data.whole("quantity");
                    var start = data.date("start");
                    var end = data.date("end");
                    load(() -> b.production().create(s, number, source.line().id(), source.bom().id(), quantity, start,
                            end), () -> app.navigate("Production Planning"));
                }));
    }

    Node capacityAndSchedulingPanel() {
        var box = new VBox(14);
        app.run(() -> b.scheduling().analyze(s, LocalDate.now()), overview -> {
            var bottleneckTable = table(overview.bottleneckRows(),
                    col("Work center / Workshop", CapacityBottleneckRow::resourceName),
                    col("Daily capacity", r -> Display.number(r.dailyCapacityUnits()) + " units/day"),
                    col("Pending workload", r -> Display.number(r.pendingUnits()) + " units"),
                    col("Queue (workdays)", r -> Display.number(r.backlogWorkDays()) + " day(s)"),
                    col("Load %", r -> r.loadPercent() + "%"),
                    col("Status", r -> r.bottleneck() ? "BOTTLENECK" : (r.pendingUnits() == 0 ? "IDLE" : "ACTIVE")),
                    col("Operational recommendation", CapacityBottleneckRow::recommendation));
            var scheduleTable = table(overview.schedulePlans(),
                    col("Production", p -> "#" + p.productionOrderId() + " · " + p.productionNumber()),
                    col("Customer order", p -> "#" + p.customerOrderId() + " · " + p.customerOrderNumber()),
                    col("Cutting window", p -> p.cuttingStart() + " → " + p.cuttingEnd()),
                    col("Sewing / Workshop window", p -> p.sewingStart() + " → " + p.sewingEnd()),
                    col("Quality window", p -> p.qualityStart() + " → " + p.qualityEnd()),
                    col("Order due date", p -> p.orderDueDate() == null ? "Not set" : p.orderDueDate().toString()),
                    col("Schedule status", p -> p.delayDays() > 0 ? "DELAYED (" + p.delayDays() + "d)" : "ON TIME"),
                    col("Limiting stage", ProductionSchedulePlan::bottleneckStage));
            box.getChildren().setAll(
                    panel("Capacity & bottleneck analysis — Primary bottleneck: " + overview.primaryBottleneckName(),
                            bottleneckTable),
                    panel("Finite-capacity production schedule & bottleneck forecast (EDD priority)",
                            scheduleTable));
        });
        return box;
    }

    private void configureWorkCenterCapacities() {
        app.run(() -> b.scheduling().workCenters(s), centers -> {
            long cutCap = 400L, sewCap = 250L, qcCap = 500L;
            boolean workSaturdays = true;
            for (var wc : centers) {
                if (wc.stage() == WorkCenterStage.CUTTING) {
                    cutCap = wc.dailyCapacityUnits();
                    workSaturdays = wc.workSaturdays();
                } else if (wc.stage() == WorkCenterStage.SEWING) {
                    sewCap = wc.dailyCapacityUnits();
                } else if (wc.stage() == WorkCenterStage.QUALITY_CONTROL) {
                    qcCap = wc.dailyCapacityUnits();
                }
            }
            var f = form("Configure in-house work center capacities")
                    .text("cutting", "Cutting daily capacity (units/day)", Long.toString(cutCap))
                    .text("sewing", "Sewing daily capacity (units/day)", Long.toString(sewCap))
                    .text("quality", "Quality control daily capacity (units/day)", Long.toString(qcCap))
                    .check("saturdays", "Include Saturdays as working days (Sundays are always off)", workSaturdays);
            edit(f, d -> {
                long nextCut = d.whole("cutting");
                long nextSew = d.whole("sewing");
                long nextQc = d.whole("quality");
                boolean sat = d.checked("saturdays");
                load(() -> {
                    b.scheduling().updateWorkCenter(s, WorkCenterStage.CUTTING, nextCut, sat);
                    b.scheduling().updateWorkCenter(s, WorkCenterStage.SEWING, nextSew, sat);
                    b.scheduling().updateWorkCenter(s, WorkCenterStage.QUALITY_CONTROL, nextQc, sat);
                    return true;
                }, () -> app.navigate("Production Planning"));
            });
        });
    }

    private void configureSupplierCapacity() {
        app.run(() -> b.scheduling().supplierCapacities(s), suppliers -> {
            if (suppliers.isEmpty()) {
                app.showNotice("Create a supplier in Master Data first.");
                return;
            }
            var first = suppliers.getFirst();
            var f = form("Configure subcontract workshop capacity")
                    .pick("supplier", "Workshop / supplier", suppliers, first,
                            sp -> "#" + sp.supplierId() + " · " + sp.supplierName() + " (" + sp.dailyCapacityUnits() + " units/day)")
                    .text("capacity", "Daily subcontract capacity (units/day)", Long.toString(first.dailyCapacityUnits()))
                    .text("buffer", "Transport / handover buffer (workdays, 0–30)", Integer.toString(first.leadBufferDays()));
            edit(f, d -> {
                var selected = d.choice("supplier", SupplierCapacity.class);
                long dailyCap = d.whole("capacity");
                int buffer = (int) d.whole("buffer");
                load(() -> b.scheduling().setSupplierCapacity(s, selected.supplierId(), dailyCap, buffer),
                        () -> app.navigate("Production Planning"));
            });
        });
    }

    private void cutting() {
        productionScope("Cutting", "Cutting batches, fabric allocation, consumption and waste records.",
                (body, production) -> app.run(
                        () -> all((limit, offset) -> b.cutting().list(s, production.id(), limit, offset)), rows -> {
                            var list = table(rows, col("Cutting no.", r -> "#" + r.id() + " · " + r.cuttingNumber()),
                                    col("Planned", r -> Display.number(r.plannedQuantity())),
                                    col("Completed", r -> Display.number(r.completedQuantity())),
                                    col("Status", r -> Display.status(r.status())));
                            var allocations = new VBox(10);
                            list.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
                                allocations.getChildren().clear();
                                if (selected == null)
                                    return;
                                app.run(() -> {
                                    var lotLabels = new HashMap<Long, String>();
                                    for (var a : selected.allocations()) {
                                        var lot = b.inventory().getLot(s, a.lotId());
                                        var mat = b.materials().get(s, lot.materialId());
                                        String roll = lot.rollCode().isBlank() ? "" : " / " + lot.rollCode();
                                        lotLabels.put(a.lotId(),
                                                "#" + lot.id() + " · " + mat.code() + " / " + lot.lotCode() + roll);
                                    }
                                    return lotLabels;
                                }, lotLabels -> allocations.getChildren()
                                        .setAll(panel("Material allocations", table(selected.allocations(),
                                                col("Allocation", a -> "#" + a.id()),
                                                col("Lot", a -> lotLabels.getOrDefault(a.lotId(), "#" + a.lotId())),
                                                col("Allocated", a -> Display.quantity(a.quantity()))))));
                            });
                            body.getChildren()
                                    .setAll(tools(action("+ Cutting batch", Permission.MANAGE_PRODUCTION,
                                            () -> app.run(() -> b.settings().suggestNextNumber(s, DocumentType.CUTTING_BATCH),
                                                    nextNo -> edit(form("Create cutting batch").text("number", "Cutting no.", nextNo)
                                                            .text("quantity", "Planned (units)", "1"), data -> {
                                                                String number = data.text("number");
                                                                long quantity = data.whole("quantity");
                                                                load(() -> b.cutting().create(s, number, production.id(),
                                                                        quantity), () -> app.navigate("Cutting"));
                                                            }))),
                                            selected("Allocate fabric", Permission.MANAGE_PRODUCTION, list,
                                                    this::allocate),
                                            selected("Complete cutting", Permission.MANAGE_PRODUCTION, list,
                                                    this::completeCutting),
                                            selected("Cancel batch", Permission.MANAGE_PRODUCTION, list,
                                                    row -> load(() -> b.cutting().cancel(s, row.id()),
                                                            () -> app.navigate("Cutting")))),
                                            panel("Cutting batches", list), allocations);
                        }));
    }

    private record LotChoice(StockLot lot, String material) {
        String title() {
            return material + " · " + lot.lotCode() + " / " + lot.rollCode() + " · "
                    + Display.quantity(lot.availableQuantity()) + " available";
        }
    }

    private void allocate(CuttingRecord cutting) {
        app.run(() -> {
            var choices = new ArrayList<LotChoice>();
            for (var warehouse : warehouses())
                for (var lot : all((limit, offset) -> b.inventory().lots(s, warehouse.id(), limit, offset)))
                    if (lot.availableQuantity() > 0) {
                        var material = b.materials().get(s, lot.materialId());
                        choices.add(new LotChoice(lot,
                                material.name() + " (" + Display.unit(material.unit()) + ") · " + warehouse.name()));
                    }
            return choices;
        }, choices -> edit(
                form("Allocate material to cutting").pick("lot", "Material / lot / roll", choices, LotChoice::title)
                        .text("quantity", "Quantity to allocate (material unit)", "1"),
                data -> {
                    long lot = data.choice("lot", LotChoice.class).lot().id(), quantity = data.fixed("quantity");
                    load(() -> b.cutting().allocate(s, cutting.id(), lot, quantity), () -> app.navigate("Cutting"));
                }));
    }

    private void completeCutting(CuttingRecord cutting) {
        var f = form("Complete cutting - " + cutting.cuttingNumber()).note("Full batch: " + cutting.plannedQuantity()
                + " units. Enter gross consumption and waste for each allocation; unused allocations may be 0.");
        for (var allocation : cutting.allocations())
            f.text("g-" + allocation.id(), "Allocation " + allocation.id() + " - Gross consumption",
                    Display.quantity(allocation.quantity())).text("w-" + allocation.id(), "Waste (material unit)", "0");
        edit(f, data -> {
            var inputs = new ArrayList<CuttingConsumptionInput>();
            for (var a : cutting.allocations())
                inputs.add(new CuttingConsumptionInput(a.id(), data.fixed("g-" + a.id()), data.fixed("w-" + a.id())));
            String key = operation();
            load(() -> b.cutting().complete(s, key, cutting.id(), cutting.plannedQuantity(), inputs),
                    () -> app.navigate("Cutting"));
        });
    }

    private void sewing() {
        productionScope("Sewing", "Batches received from cutting and completed or rejected production quantities.",
                (body, production) -> app
                        .run(() -> all((limit, offset) -> b.sewing().list(s, production.id(), limit, offset)), rows -> {
                            var list = table(rows, col("Sewing no.", r -> "#" + r.id() + " · " + r.sewingNumber()),
                                    col("Received", r -> Display.number(r.receivedQuantity())),
                                    col("Completed", r -> Display.number(r.completedQuantity())),
                                    col("Rejected", r -> Display.number(r.rejectedQuantity())),
                                    col("Pending", r -> Display.number(r.pendingQuantity())));
                            var progressBox = new VBox(10);
                            list.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
                                progressBox.getChildren().clear();
                                if (selected == null)
                                    return;
                                app.run(() -> b.sewing().history(s, selected.id()), history -> progressBox.getChildren()
                                        .setAll(panel("Sewing progress & rejection reasons",
                                                table(history, col("Entry", p -> "#" + p.id()),
                                                        col("Completed", p -> Display.number(p.completedQuantity())),
                                                        col("Rejected", p -> Display.number(p.rejectedQuantity())),
                                                        col("Rejection reason",
                                                                p -> Objects.toString(p.rejectionReason(), "—")),
                                                        col("Time (UTC+3)", p -> Display.time(p.occurredAt()))))));
                            });
                            body.getChildren().setAll(tools(action("+ Receive from cutting",
                                    Permission.MANAGE_PRODUCTION,
                                    () -> app.run(() -> new SewingCreateOptions(
                                            all((limit, offset) -> b.cutting().list(s, production.id(), limit, offset)),
                                            b.settings().suggestNextNumber(s, DocumentType.SEWING_RECORD)),
                                            opts -> {
                                                edit(form("Receive for sewing").text("number", "Sewing no.", opts.nextNumber())
                                                        .pick("cut", "Cutting batch",
                                                                opts.cuts().stream().filter(c -> c.completedQuantity() > 0)
                                                                        .toList(),
                                                                CuttingRecord::cuttingNumber)
                                                        .text("quantity", "Received (units)", "1"), data -> {
                                                            String number = data.text("number");
                                                            long cut = data.choice("cut", CuttingRecord.class).id(),
                                                                    quantity = data.whole("quantity");
                                                            load(() -> b.sewing().receive(s, number, cut, quantity),
                                                                    () -> app.navigate("Sewing"));
                                                        });
                                            })),
                                    selected("Record progress", Permission.MANAGE_PRODUCTION, list,
                                            row -> row.pendingQuantity() > 0,
                                            row -> edit(form("Sewing progress")
                                                    .note(row.pendingQuantity() + " units awaiting processing.")
                                                    .text("completed", "Completed (units)", "0")
                                                    .text("rejected", "Rejected (units)", "0")
                                                    .text("reason", "Rejection reason", ""), data -> {
                                                        long completed = data.whole("completed"),
                                                                rejected = data.whole("rejected");
                                                        String reason = data.text("reason"), key = operation();
                                                        load(() -> b.sewing().recordProgress(s, key, row.id(),
                                                                completed, rejected, reason),
                                                                () -> app.navigate("Sewing"));
                                                    }))),
                                    panel("Sewing records", list), progressBox);
                        }));
    }

    private record SewingCreateOptions(List<CuttingRecord> cuts, String nextNumber) {
    }

    private record InspectionOptions(List<SewingRecord> sewing, List<Warehouse> warehouses, String nextNumber) {
    }

    private void quality() {
        productionScope("Quality Control",
                "Inspection records, acceptance decisions and finished goods ready for shipment.",
                (body, production) -> app.run(
                        () -> all((limit, offset) -> b.quality().list(s, production.id(), limit, offset)), rows -> {
                            var list = table(rows, col("Inspection", r -> "#" + r.id() + " · " + r.inspectionNumber()),
                                    col("Inspected", r -> Display.number(r.inspectedQuantity())),
                                    col("Accepted", r -> Display.number(r.acceptedQuantity())),
                                    col("Rejected", r -> Display.number(r.rejectedQuantity())),
                                    col("Pending", r -> Display.number(r.pendingQuantity())));
                            var decisionBox = new VBox(10);
                            list.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
                                decisionBox.getChildren().clear();
                                if (selected == null)
                                    return;
                                app.run(() -> b.quality().history(s, selected.id()),
                                        decisions -> decisionBox.getChildren()
                                                .setAll(panel("Quality decisions & rejection reasons",
                                                        table(decisions, col("Decision", d -> "#" + d.id()),
                                                                col("Accepted",
                                                                        d -> Display.number(d.acceptedQuantity())),
                                                                col("Rejected",
                                                                        d -> Display.number(d.rejectedQuantity())),
                                                                col("Rejection reason",
                                                                        d -> Objects.toString(d.rejectionReason(),
                                                                                "—")),
                                                                col("Time (UTC+3)",
                                                                        d -> Display.time(d.occurredAt()))))));
                            });
                            body.getChildren().setAll(tools(action("+ Create inspection", Permission.MANAGE_QUALITY,
                                    () -> app.run(() -> new InspectionOptions(
                                            all((limit, offset) -> b.sewing().list(s, production.id(), limit, offset)),
                                            warehouses(),
                                            b.settings().suggestNextNumber(s, DocumentType.QUALITY_INSPECTION)), choices -> {
                                                edit(form("Quality inspection").text("number", "Inspection no.", choices.nextNumber())
                                                        .pick("sewing", "Sewing record", choices.sewing(),
                                                                SewingRecord::sewingNumber)
                                                        .pick("warehouse", "Finished goods warehouse",
                                                                choices.warehouses(), Warehouse::name)
                                                        .text("quantity", "To inspect (units)", "1"), data -> {
                                                            String number = data.text("number");
                                                            long sewing = data.choice("sewing", SewingRecord.class)
                                                                    .id(),
                                                                    warehouse = data
                                                                            .choice("warehouse", Warehouse.class).id(),
                                                                    quantity = data.whole("quantity");
                                                            load(() -> b.quality().createInspection(s, number, sewing,
                                                                    warehouse, quantity),
                                                                    () -> app.navigate("Quality Control"));
                                                        });
                                            })),
                                    selected("Record decision", Permission.MANAGE_QUALITY, list,
                                            row -> row.pendingQuantity() > 0,
                                            row -> edit(form("Quality decision")
                                                    .note(row.pendingQuantity() + " units awaiting a decision.")
                                                    .text("accepted", "Accepted (units)", "0")
                                                    .text("rejected", "Rejected (units)", "0")
                                                    .text("reason", "Rejection reason", ""), data -> {
                                                        long accepted = data.whole("accepted"),
                                                                rejected = data.whole("rejected");
                                                        String reason = data.text("reason"), key = operation();
                                                        load(() -> b.quality().decide(s, key, row.id(), accepted,
                                                                rejected, reason),
                                                                () -> app.navigate("Quality Control"));
                                                    }))),
                                    panel("Quality inspections", list), decisionBox,
                                    note("Only accepted and available finished goods can be added to shipments."));
                        }));
    }

    private record CostDetails(com.regulon.costing.domain.CostEstimate estimate,
            com.regulon.costing.domain.MaterialCostPosting materialPosting,
            List<com.regulon.costing.domain.OperationCost> operations, Map<Long, Material> materials) {
    }

    private void costing() {
        productionScope("Costing", "Recorded material and operation costs; amounts are in Turkish lira.",
                (body, production) -> app.run(() -> b.costing().productionSummary(s, production.id()), summary -> {
                    var estimate = label(
                            summary.estimateRecorded() ? Display.money(summary.estimatedTotalMinor()) : "Not recorded",
                            "metric-value");
                    var actual = label(summary.materialCostsRecorded() || summary.operationEntryCount() > 0
                            ? Display.money(summary.actualTotalMinor())
                            : "Not recorded", "metric-value");
                    var estimateButton = action("Create estimate", Permission.MANAGE_COSTING,
                            () -> costRates(production, false));
                    estimateButton.setDisable(summary.estimateRecorded());
                    var materialButton = action("Record material costs", Permission.MANAGE_COSTING,
                            () -> costRates(production, true));
                    materialButton.setDisable(summary.materialCostsRecorded());
                    body.getChildren()
                            .setAll(new HBox(16, panel("Estimated", estimate), panel("Recorded actual costs", actual)),
                                    tools(estimateButton, materialButton,
                                            action("+ Operation cost", Permission.MANAGE_COSTING,
                                                    () -> edit(form("Operation cost")
                                                            .text("description", "Description", "")
                                                            .text("amount", "Amount (TRY)", "0"), data -> {
                                                                long amount = data.money("amount");
                                                                String description = data.text("description"),
                                                                        key = operation();
                                                                load(() -> b.costing().recordOperationCost(s, key,
                                                                        production.id(), description, amount),
                                                                        () -> app.navigate("Costing"));
                                                            }))),
                                    note("Material cost " + (summary.materialCostsRecorded() ? "recorded."
                                            : "has not been recorded; the displayed amount may not represent the full cost.")));
                    app.run(() -> {
                        var est = summary.estimateRecorded() ? b.costing().getEstimate(s, production.id()) : null;
                        var matPost = summary.materialCostsRecorded()
                                ? b.costing().getMaterialPosting(s, production.id())
                                : null;
                        var ops = b.costing().operationHistory(s, production.id());
                        var matMap = new HashMap<Long, Material>();
                        for (var m : materials())
                            matMap.put(m.id(), m);
                        return new CostDetails(est, matPost, ops, matMap);
                    }, details -> {
                        if (details.estimate() != null) {
                            body.getChildren().add(panel("Cost estimate breakdown",
                                    note("Estimated material total: "
                                            + Display.money(details.estimate().materialTotalMinor())
                                            + " · Estimated operation total: "
                                            + Display.money(details.estimate().operationTotalMinor())),
                                    table(details.estimate().materials(),
                                            col("Material",
                                                    l -> details.materials().containsKey(l.materialId())
                                                            ? "#" + l.materialId() + " · "
                                                                    + details.materials().get(l.materialId()).code()
                                                                    + " - "
                                                                    + details.materials().get(l.materialId()).name()
                                                            : "#" + l.materialId()),
                                            col("Planned qty", l -> Display.quantity(l.quantity())),
                                            col("Unit cost", l -> Display.money(l.unitCostMinor())),
                                            col("Estimated total", l -> Display.money(l.totalMinor())))));
                        }
                        if (details.materialPosting() != null) {
                            body.getChildren().add(panel("Actual material cost lines",
                                    table(details.materialPosting().materials(),
                                            col("Material",
                                                    l -> details.materials().containsKey(l.materialId())
                                                            ? "#" + l.materialId() + " · "
                                                                    + details.materials().get(l.materialId()).code()
                                                                    + " - "
                                                                    + details.materials().get(l.materialId()).name()
                                                            : "#" + l.materialId()),
                                            col("Gross qty", l -> Display.quantity(l.quantity())),
                                            col("Unit cost", l -> Display.money(l.unitCostMinor())),
                                            col("Actual total", l -> Display.money(l.totalMinor())))));
                        }
                        body.getChildren()
                                .add(panel("Operation costs",
                                        table(details.operations(), col("Description", r -> r.description()),
                                                col("Amount", r -> Display.money(r.amountMinor())),
                                                col("Time (UTC+3)", r -> Display.time(r.occurredAt())))));
                    });
                }));
    }

    private record CostRateOptions(Map<Long, Material> materials, Map<Long, Long> latestPurchasePrices) {
    }

    private void costRates(ProductionOrder production, boolean actual) {
        app.run(() -> {
            var names = new LinkedHashMap<Long, Material>();
            for (var line : b.production().materials(s, production.id()))
                names.put(line.materialId(), b.materials().get(s, line.materialId()));
            return new CostRateOptions(names, b.accounting().latestMaterialPurchasePrices(s));
        }, options -> {
            var materials = options.materials();
            var latestPrices = options.latestPurchasePrices();
            var f = form(actual ? "Actual material cost" : "Cost estimate").note(
                    "Prices are per whole material unit (TRY). Latest recorded purchase prices are pre-filled automatically.");
            materials.forEach((id, material) -> f.text("m-" + id,
                    material.name() + " · ₺ / " + Display.unit(material.unit()),
                    Display.decimalMinor(latestPrices.getOrDefault(id, 0L))));
            if (!actual)
                f.text("operation", "Estimated operation total (TRY)", "0");
            edit(f, data -> {
                var rates = new HashMap<Long, Long>();
                materials.forEach((id, material) -> rates.put(id, data.money("m-" + id)));
                String key = operation();
                if (actual)
                    load(() -> b.costing().recordMaterialCosts(s, key, production.id(), rates),
                            () -> app.navigate("Costing"));
                else {
                    long operation = data.money("operation");
                    load(() -> b.costing().estimate(s, key, production.id(), rates, operation),
                            () -> app.navigate("Costing"));
                }
            });
        });
    }

    private void shipments() {
        var content = app.page("Shipments",
                "Draft shipments and posted dispatch records. Only quality-approved stock is used.");
        app.run(() -> all((limit, offset) -> b.shipments().list(s, null, limit, offset)), rows -> {
            var list = table(rows, col("Shipment no.", r -> "#" + r.id() + " · " + r.shipmentNumber()),
                    col("Status", r -> Display.status(r.status())),
                    col("Quantity", r -> Display.number(r.items().stream().mapToLong(i -> i.quantity()).sum())),
                    col("Posted (UTC)", r -> r.postedAt() == null ? "—" : r.postedAt()));
            var details = new VBox(12);
            list.getSelectionModel().selectedItemProperty().addListener((obs, old, selected) -> {
                details.getChildren().clear();
                if (selected == null)
                    return;
                app.run(() -> {
                    var stockLabels = new HashMap<Long, String>();
                    for (var item : selected.items()) {
                        var stock = b.shipments().finishedStock(s, item.finishedStockId());
                        var prod = b.production().get(s, stock.productionOrderId());
                        var variant = b.products().getVariant(s, stock.variantId());
                        stockLabels.put(item.finishedStockId(),
                                "#" + stock.id() + " · " + prod.productionNumber() + " / " + variant.sku());
                    }
                    return stockLabels;
                }, stockLabels -> {
                    var itemTable = table(selected.items(),
                            col("Line", r -> "#" + r.id()),
                            col("Finished stock",
                                    r -> stockLabels.getOrDefault(r.finishedStockId(), "#" + r.finishedStockId())),
                            col("Quantity", r -> Display.number(r.quantity())));
                    boolean draft = selected.status() == ShipmentStatus.DRAFT;
                    var editItem = selected("Edit item quantity", Permission.MANAGE_SHIPMENTS, itemTable, i -> draft, i -> edit(
                            form("Shipment item quantity - #" + i.id())
                                    .text("quantity", "To ship (units)", "" + i.quantity()),
                            data -> {
                                long quantity = data.whole("quantity");
                                load(() -> b.shipments().updateItem(s, selected.id(), i.id(), quantity),
                                        () -> app.navigate("Shipments"));
                            }));
                    var removeItem = selected("Remove item", Permission.MANAGE_SHIPMENTS, itemTable, i -> draft,
                            i -> load(() -> b.shipments().removeItem(s, selected.id(), i.id()),
                                    () -> app.navigate("Shipments")));
                    for (var control : List.of(editItem, removeItem)) {
                        control.setVisible(draft && app.can(Permission.MANAGE_SHIPMENTS));
                        control.setManaged(control.isVisible());
                    }
                    var panelBox = draft && app.can(Permission.MANAGE_SHIPMENTS)
                            ? panel("Shipment lines", tools(editItem, removeItem), itemTable)
                            : panel("Shipment lines", itemTable);
                    details.getChildren().setAll(panelBox);
                });
            });
            content.getChildren()
                    .addAll(tools(
                            action("+ New shipment", Permission.MANAGE_SHIPMENTS,
                                    () -> app.run(() -> new CreateShipmentOptions(orders(),
                                            b.settings().suggestNextNumber(s, DocumentType.SHIPMENT)),
                                            options -> edit(
                                                    form("Create shipment").text("number", "Shipment no.", options.nextNumber()).pick(
                                                            "order", "Order", options.orders(), CustomerOrder::orderNumber),
                                                    data -> {
                                                        String number = data.text("number");
                                                        long order = data.choice("order", CustomerOrder.class).id();
                                                        load(() -> b.shipments().create(s, number, order),
                                                                () -> app.navigate("Shipments"));
                                                    }))),
                            selected("Add finished goods", Permission.MANAGE_SHIPMENTS, list,
                                    row -> row.status() == ShipmentStatus.DRAFT, this::addShipmentItem),
                            selected("Post shipment", Permission.MANAGE_SHIPMENTS, list,
                                    row -> row.status() == ShipmentStatus.DRAFT && !row.items().isEmpty(), row -> {
                                        String key = operation();
                                        load(() -> b.shipments().post(s, key, row.id()),
                                                () -> app.navigate("Shipments"));
                                    }),
                            selected("Cancel draft", Permission.MANAGE_SHIPMENTS, list,
                                    row -> row.status() == ShipmentStatus.DRAFT,
                                    row -> load(() -> b.shipments().cancel(s, row.id()),
                                            () -> app.navigate("Shipments")))),
                            panel("Shipment records", list), details,
                            note("A posted dispatch does not confirm delivery to the recipient. Draft shipments do not reserve stock."));
        });
    }

    private record CreateShipmentOptions(List<CustomerOrder> orders, String nextNumber) {
    }

    private record StockChoice(com.regulon.shipment.domain.FinishedStock stock, String title) {
    }

    private void addShipmentItem(Shipment shipment) {
        app.run(() -> {
            var choices = new ArrayList<StockChoice>();
            for (var row : all((limit, offset) -> b.shipments().availableStock(s, shipment.orderId(), limit, offset))) {
                var prod = b.production().get(s, row.productionOrderId());
                var variant = b.products().getVariant(s, row.variantId());
                choices.add(new StockChoice(row, "#" + row.id() + " · " + prod.productionNumber() + " · "
                        + variant.sku() + " (" + row.availableQuantity() + " units)"));
            }
            return choices;
        }, stock -> edit(form("Add finished goods to shipment")
                .pick("stock", "Approved finished stock", stock, StockChoice::title)
                .text("quantity", "To ship (units)", "1"), data -> {
                    long selected = data.choice("stock", StockChoice.class).stock().id(),
                            quantity = data.whole("quantity");
                    load(() -> b.shipments().addItem(s, shipment.id(), selected, quantity),
                            () -> app.navigate("Shipments"));
                }));
    }

    private void reports() {
        productionScope("Reports", "Production stages, material traceability and lot/roll consumption.",
                (body, production) -> app.run(() -> b.reports().productionOverview(s, production.id()), overview -> {
                    var metrics = new HBox(12, metric("Planned", overview.plannedQuantity()),
                            metric("Quality approved", overview.qualityAccepted()),
                            metric("Shipped", overview.shippedQuantity()));
                    metrics.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
                    body.getChildren().setAll(metrics,
                            panel("Pending work",
                                    label("Awaiting cutting: " + overview.cuttingPending() + " - Awaiting sewing: "
                                            + overview.sewingPending() + " - Awaiting quality: "
                                            + overview.qualityPending(), "muted")));
                    app.run(() -> all((limit, offset) -> b.reports().fabricTrace(s, production.id(), limit, offset)),
                            rows -> body.getChildren().add(panel("Lot / roll traceability", table(rows,
                                    col("Material", r -> r.materialCode()), col("Lot", r -> r.lotCode()),
                                    col("Roll", r -> r.rollCode()),
                                    col("Gross consumption", r -> Display.quantity(r.grossQuantity())),
                                    col("Waste", r -> Display.quantity(r.wasteQuantity())),
                                    col("Net usage", r -> Display.quantity(r.usefulQuantity()))))));
                }));
    }

    private record Definitions(List<Customer> customers, List<Material> materials, List<Warehouse> warehouses,
            List<Supplier> suppliers) {
    }

    private void definitions() {
        var content = app.page("Master Data",
                "Customers, materials, warehouses and suppliers. Manage product cards in Products.");
        app.run(() -> new Definitions(all((l, o) -> b.customers().list(s, l, o)), materials(), warehouses(),
                all((l, o) -> b.suppliers().list(s, l, o))), data -> {
                    var customers = table(data.customers(), col("Code", c -> "#" + c.id() + " · " + c.code()),
                            col("Customer", Customer::name), col("Email", c -> Objects.toString(c.email(), "—")),
                            col("Phone", c -> Objects.toString(c.phone(), "—")));
                    var materialList = table(data.materials(), col("Code", m -> "#" + m.id() + " · " + m.code()),
                            col("Material", Material::name), col("Unit", m -> Display.unit(m.unit())));
                    var warehouseList = table(data.warehouses(), col("Code", w -> "#" + w.id() + " · " + w.code()),
                            col("Warehouse", Warehouse::name));
                    var suppliers = table(data.suppliers(), col("Code", sp -> "#" + sp.id() + " · " + sp.code()),
                            col("Supplier", Supplier::name), col("Email", sp -> Objects.toString(sp.email(), "—")),
                            col("Phone", sp -> Objects.toString(sp.phone(), "—")));
                    content.getChildren()
                            .add(new TabPane(
                                    tab("Customers",
                                            new VBox(14,
                                                    tools(action("+ Customer", Permission.MANAGE_CUSTOMERS,
                                                            () -> editCustomer(null)),
                                                            selected("Edit customer", Permission.MANAGE_CUSTOMERS,
                                                                    customers, this::editCustomer)),
                                                    customers)),
                                    tab("Materials",
                                            new VBox(14,
                                                    tools(action("+ Material", Permission.MANAGE_MATERIALS,
                                                            () -> editMaterial(null)),
                                                            selected("Edit material", Permission.MANAGE_MATERIALS,
                                                                    materialList, this::editMaterial)),
                                                    materialList)),
                                    tab("Warehouses",
                                            new VBox(14,
                                                    tools(action("+ Warehouse", Permission.MANAGE_WAREHOUSES,
                                                            () -> editWarehouse(null)),
                                                            selected("Edit warehouse", Permission.MANAGE_WAREHOUSES,
                                                                    warehouseList, this::editWarehouse)),
                                                    warehouseList)),
                                    tab("Suppliers", new VBox(14,
                                            tools(action("+ Supplier", Permission.MANAGE_SUPPLIERS,
                                                    () -> editSupplier(null)),
                                                    selected("Edit supplier", Permission.MANAGE_SUPPLIERS,
                                                            suppliers, this::editSupplier)),
                                            suppliers))));
                });
    }

    private void editCustomer(Customer current) {
        edit(form(current == null ? "New customer" : "Edit customer - #" + current.id())
                .text("code", "Code", current == null ? "" : current.code())
                .text("name", "Customer name", current == null ? "" : current.name())
                .text("email", "Email (optional)", current == null || current.email() == null ? "" : current.email())
                .text("phone", "Phone (optional)", current == null || current.phone() == null ? "" : current.phone()), d -> {
                    String code = d.text("code"), name = d.text("name"), email = d.text("email"),
                            phone = d.text("phone");
                    load(() -> current == null
                            ? b.customers().create(s, code, name, email, phone)
                            : b.customers().update(s, current.id(), code, name, email, phone),
                            () -> app.navigate("Master Data"));
                });
    }

    private void editSupplier(Supplier current) {
        edit(form(current == null ? "New supplier" : "Edit supplier - #" + current.id())
                .text("code", "Code", current == null ? "" : current.code())
                .text("name", "Supplier name", current == null ? "" : current.name())
                .text("email", "Email (optional)", current == null || current.email() == null ? "" : current.email())
                .text("phone", "Phone (optional)", current == null || current.phone() == null ? "" : current.phone()), d -> {
                    String code = d.text("code"), name = d.text("name"), email = d.text("email"),
                            phone = d.text("phone");
                    load(() -> current == null
                            ? b.suppliers().create(s, code, name, email, phone)
                            : b.suppliers().update(s, current.id(), code, name, email, phone),
                            () -> app.navigate("Master Data"));
                });
    }

    private void editMaterial(Material current) {
        app.run(() -> current != null ? current.unit() : b.settings().get(s).defaultMaterialUnit(), initialUnit -> {
            var f = form(current == null ? "New material" : "Edit material - #" + current.id())
                    .text("code", "Material code", current == null ? "" : current.code())
                    .text("name", "Material name", current == null ? "" : current.name())
                    .pick("unit", "Unit", List.of(MaterialUnit.values()), initialUnit, Display::unit);
            if (current != null) f.note("Note: Material unit cannot be changed if the material is already used in BOMs, stock lots or purchase orders.");
            edit(f, d -> {
                String code = d.text("code"), name = d.text("name");
                var unit = d.choice("unit", MaterialUnit.class);
                load(() -> current == null
                        ? b.materials().create(s, code, name, unit)
                        : b.materials().update(s, current.id(), code, name, unit),
                        () -> app.navigate("Master Data"));
            });
        });
    }

    private void editWarehouse(Warehouse current) {
        edit(form(current == null ? "New warehouse" : "Edit warehouse - #" + current.id())
                .text("code", "Warehouse code", current == null ? "" : current.code())
                .text("name", "Warehouse name", current == null ? "" : current.name()), d -> {
            String code = d.text("code"), name = d.text("name");
            load(() -> current == null
                    ? b.warehouses().create(s, code, name)
                    : b.warehouses().update(s, current.id(), code, name),
                    () -> app.navigate("Master Data"));
        });
    }

    private void management() {
        var content = app.page("Administration", "Users, role assignments, security history and database backups.");
        app.run(() -> b.auth().listUsers(s), users -> {
            var userLabels = new HashMap<Long, String>();
            for (var u : users)
                userLabels.put(u.id(), "#" + u.id() + " · " + u.username());
            var list = table(users, col("User", u -> "#" + u.id() + " · " + u.username()),
                    col("Status", u -> u.active() ? "Active" : "Inactive"), col("Roles", u -> u.roles().stream()
                            .map(Display::role).sorted().collect(java.util.stream.Collectors.joining(", "))));
            content.getChildren()
                    .addAll(tools(action("+ User", Permission.MANAGE_USERS, this::createUser),
                            selected("Edit roles", Permission.MANAGE_USERS, list, this::editRoles),
                            selected("Reset password / unlock", Permission.MANAGE_USERS, list, this::resetUserPassword),
                            selected("Toggle active status", Permission.MANAGE_USERS, list, user -> load(() -> {
                                b.auth().setActive(s, user.id(), !user.active());
                                return true;
                            }, () -> app.navigate("Administration"))),
                            action("Create backup", Permission.MANAGE_BACKUPS, this::backup),
                            action("Restore backup to new file", Permission.MANAGE_BACKUPS, this::restoreBackup)), panel("Users", list));
            app.run(() -> all((l, o) -> b.reports().securityAudit(s, l, o)), events -> content.getChildren()
                    .add(panel("Security history", table(events,
                            col("Audit", e -> "#" + e.id()),
                            col("Event", e -> Display.audit(e.eventType())),
                            col("Actor", e -> e.actorUserId() == null ? "—" : userLabels.getOrDefault(e.actorUserId(), "#" + e.actorUserId())),
                            col("Target user", e -> e.subjectUserId() == null ? "—" : userLabels.getOrDefault(e.subjectUserId(), "#" + e.subjectUserId())),
                            col("Time (UTC+3)",
                                    e -> Display.time(java.time.Instant.ofEpochMilli(e.occurredAtMillis()).toString()))))));
        });
    }

    private void resetUserPassword(UserView user) {
        edit(form("Reset password & unlock - #" + user.id() + " · " + user.username())
                .secret("password", "New password (12–128 characters)")
                .secret("confirm", "Confirm new password")
                .note("Resets the user's password, clears any failed login lockouts, and invalidates other active sessions."),
                data -> {
                    char[] secret = data.secret("password");
                    char[] confirm = data.secret("confirm");
                    if (!Arrays.equals(secret, confirm)) {
                        Arrays.fill(secret, '\0');
                        Arrays.fill(confirm, '\0');
                        app.showNotice("Passwords do not match.");
                        return;
                    }
                    Arrays.fill(confirm, '\0');
                    app.run(() -> {
                        try {
                            b.auth().resetPassword(s, user.id(), secret);
                            return true;
                        } finally {
                            Arrays.fill(secret, '\0');
                        }
                    }, ignored -> {
                        app.navigate("Administration");
                        app.showNotice("Password reset for " + user.username() + ".");
                    });
                });
    }

    void changeOwnPassword() {
        edit(form("Change password")
                .secret("current", "Current password")
                .secret("password", "New password (12–128 characters)")
                .secret("confirm", "Confirm new password"), data -> {
                    char[] current = data.secret("current");
                    char[] next = data.secret("password");
                    char[] confirm = data.secret("confirm");
                    if (!Arrays.equals(next, confirm)) {
                        Arrays.fill(current, '\0');
                        Arrays.fill(next, '\0');
                        Arrays.fill(confirm, '\0');
                        app.showNotice("New passwords do not match.");
                        return;
                    }
                    Arrays.fill(confirm, '\0');
                    app.run(() -> {
                        try {
                            b.auth().changePassword(s, current, next);
                            return true;
                        } finally {
                            Arrays.fill(current, '\0');
                            Arrays.fill(next, '\0');
                        }
                    }, ignored -> app.showNotice("Your password has been updated."));
                });
    }

    private EntryForm roleFields(EntryForm f, Set<Role> current) {
        for (var role : Role.values())
            f.check(role.name(), Display.role(role), current.contains(role));
        return f;
    }

    private Set<Role> roles(EntryForm.Values data) {
        var roles = EnumSet.noneOf(Role.class);
        for (var role : Role.values())
            if (data.checked(role.name()))
                roles.add(role);
        return Set.copyOf(roles);
    }

    private void createUser() {
        edit(roleFields(
                form("Create user").text("username", "Username", "").secret("password", "Password (12–128 characters)"),
                Set.of(Role.VIEWER)), data -> {
                    String username = data.text("username");
                    char[] secret = data.secret("password");
                    var roles = roles(data);
                    load(() -> {
                        try {
                            return b.auth().createUser(s, username, secret, roles);
                        } finally {
                            Arrays.fill(secret, '\0');
                        }
                    }, () -> app.navigate("Administration"));
                });
    }

    private void editRoles(UserView user) {
        edit(roleFields(form("Roles - " + user.username()), user.roles()), data -> {
            var roles = roles(data);
            load(() -> {
                b.auth().setRoles(s, user.id(), roles);
                return true;
            }, () -> app.navigate("Administration"));
        });
    }

    private void backup() {
        var chooser = new FileChooser();
        chooser.setTitle("New REGULON backup");
        chooser.setInitialFileName("regulon-" + LocalDate.now() + "-" + System.currentTimeMillis() + ".db");
        var selected = chooser.showSaveDialog(app.window());
        if (selected != null)
            app.run(() -> {
                Path created = b.backups().create(s, selected.toPath());
                app.images().exportTo(created);
                return created;
            }, path -> app.showNotice("Backup and product photos saved: " + path.getFileName()));
    }

    private void restoreBackup() {
        var openChooser = new FileChooser();
        openChooser.setTitle("Select REGULON backup (.db) to restore");
        openChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("REGULON Backup (*.db)", "*.db"));
        var source = openChooser.showOpenDialog(app.window());
        if (source == null)
            return;
        var saveChooser = new FileChooser();
        saveChooser.setTitle("Choose new destination file (.db) for restored workspace");
        saveChooser.setInitialFileName("restored-" + LocalDate.now() + "-" + System.currentTimeMillis() + ".db");
        saveChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SQLite Workspace (*.db)", "*.db"));
        var target = saveChooser.showSaveDialog(app.window());
        if (target == null)
            return;
        Path backupPath = source.toPath();
        Path destinationPath = target.toPath();
        app.run(() -> {
            b.auth().permissions(s);
            Path restored = com.regulon.common.infrastructure.database.SqliteSnapshots.restore(
                    backupPath, new com.regulon.common.infrastructure.database.DatabaseConfig(destinationPath, 5000));
            ProductImages.copyAssets(backupPath, restored);
            return restored;
        }, restored -> {
            app.navigate("Administration");
            app.showNotice("Backup and product photos restored to new file: " + restored.getFileName());
        });
    }

    private record SettingsViewData(SystemSettings settings, Map<DocumentType, String> nextNumbers) {
    }

    private record SettingItemRow(String section, String parameter, String value) {
    }

    private record PrefixTemplateRow(String documentType, String prefix, String nextSuggested) {
    }

    private void settings() {
        var content = app.page("System Settings",
                "Company profile, PDF report headers, default units/thresholds and document numbering templates.");
        app.run(() -> new SettingsViewData(b.settings().get(s), b.settings().suggestAllNextNumbers(s)), data -> {
            var current = data.settings();
            var next = data.nextNumbers();
            var summaryRows = List.of(
                    new SettingItemRow("Company & Reporting", "Company name", current.companyName()),
                    new SettingItemRow("Company & Reporting", "Contact / address",
                            current.companyContact().isBlank() ? "—" : current.companyContact()),
                    new SettingItemRow("Company & Reporting", "PDF / report header", current.reportHeader()),
                    new SettingItemRow("Company & Reporting", "Default currency", current.currencyCode() + " (₺)"),
                    new SettingItemRow("Operational Defaults", "Default material unit",
                            Display.unit(current.defaultMaterialUnit())),
                    new SettingItemRow("Operational Defaults", "Default low-stock threshold",
                            Display.quantity(current.defaultLowStockThreshold())),
                    new SettingItemRow("Operational Defaults", "Default production lead time",
                            current.defaultProductionLeadDays() + " days"),
                    new SettingItemRow("Audit", "Last updated (UTC+3)", Display.time(current.updatedAt())));
            var summaryTable = table(summaryRows,
                    col("Category", SettingItemRow::section),
                    col("Setting", SettingItemRow::parameter),
                    col("Current value", SettingItemRow::value));

            var prefixRows = List.of(
                    new PrefixTemplateRow("Customer Order", current.orderPrefix(),
                            next.getOrDefault(DocumentType.CUSTOMER_ORDER, "—")),
                    new PrefixTemplateRow("Purchase Order", current.purchasePrefix(),
                            next.getOrDefault(DocumentType.PURCHASE_ORDER, "—")),
                    new PrefixTemplateRow("Production Order", current.productionPrefix(),
                            next.getOrDefault(DocumentType.PRODUCTION_ORDER, "—")),
                    new PrefixTemplateRow("Cutting Batch", current.cuttingPrefix(),
                            next.getOrDefault(DocumentType.CUTTING_BATCH, "—")),
                    new PrefixTemplateRow("Sewing Record", current.sewingPrefix(),
                            next.getOrDefault(DocumentType.SEWING_RECORD, "—")),
                    new PrefixTemplateRow("Quality Inspection", current.qualityPrefix(),
                            next.getOrDefault(DocumentType.QUALITY_INSPECTION, "—")),
                    new PrefixTemplateRow("Shipment", current.shipmentPrefix(),
                            next.getOrDefault(DocumentType.SHIPMENT, "—")),
                    new PrefixTemplateRow("Warehouse Transfer", current.transferPrefix(),
                            next.getOrDefault(DocumentType.WAREHOUSE_TRANSFER, "—")),
                    new PrefixTemplateRow("Customer Return", current.returnPrefix(),
                            next.getOrDefault(DocumentType.CUSTOMER_RETURN, "—")),
                    new PrefixTemplateRow("Subcontract Job", current.subcontractPrefix(),
                            next.getOrDefault(DocumentType.SUBCONTRACT_JOB, "—")));
            var prefixTable = table(prefixRows,
                    col("Document type", PrefixTemplateRow::documentType),
                    col("Configured prefix", PrefixTemplateRow::prefix),
                    col("Next suggested number", PrefixTemplateRow::nextSuggested));

            content.getChildren().addAll(
                    tools(action("Edit company & operational defaults", Permission.MANAGE_USERS,
                            () -> editCompanyAndDefaults(current)),
                            action("Edit document number prefixes", Permission.MANAGE_USERS,
                                    () -> editDocumentPrefixes(current))),
                    panel("Company profile, report header & operational defaults", summaryTable),
                    panel("Document number templates & live sequence preview", prefixTable),
                    note("Changes take effect immediately across new document forms, topbar company title and PDF report exports."));
        });
    }

    private void editCompanyAndDefaults(SystemSettings current) {
        var f = form("Edit company & operational defaults")
                .text("companyName", "Company name", current.companyName())
                .text("companyContact", "Company address / contact (optional)", current.companyContact())
                .text("reportHeader", "Report header title", current.reportHeader())
                .pick("defaultUnit", "Default material unit", List.of(MaterialUnit.values()),
                        current.defaultMaterialUnit(), Display::unit)
                .text("lowStock", "Default low-stock threshold (base unit)",
                        Display.quantity(current.defaultLowStockThreshold()))
                .text("leadDays", "Default production lead time (days, 1–365)",
                        Integer.toString(current.defaultProductionLeadDays()));
        edit(f, d -> {
            String companyName = d.text("companyName");
            String companyContact = d.text("companyContact");
            String reportHeader = d.text("reportHeader");
            MaterialUnit defaultUnit = d.choice("defaultUnit", MaterialUnit.class);
            long lowStock = d.fixed("lowStock");
            int leadDays = (int) d.whole("leadDays");
            var input = new SystemSettingsInput(
                    companyName, companyContact, reportHeader, defaultUnit, lowStock, leadDays,
                    current.orderPrefix(), current.purchasePrefix(), current.productionPrefix(),
                    current.cuttingPrefix(), current.sewingPrefix(), current.qualityPrefix(),
                    current.shipmentPrefix(), current.transferPrefix(), current.returnPrefix(),
                    current.subcontractPrefix());
            load(() -> b.settings().update(s, input), () -> {
                app.refreshCompanyTitle();
                app.navigate("Settings");
            });
        });
    }

    private void editDocumentPrefixes(SystemSettings current) {
        var f = form("Edit document number prefixes")
                .note("Use uppercase letters, digits, dots, underscores or hyphens (1–20 characters, e.g. SO-, PO-, PROD-).")
                .text("order", "Customer order prefix", current.orderPrefix())
                .text("purchase", "Purchase order prefix", current.purchasePrefix())
                .text("production", "Production order prefix", current.productionPrefix())
                .text("cutting", "Cutting batch prefix", current.cuttingPrefix())
                .text("sewing", "Sewing record prefix", current.sewingPrefix())
                .text("quality", "Quality inspection prefix", current.qualityPrefix())
                .text("shipment", "Shipment prefix", current.shipmentPrefix())
                .text("transfer", "Warehouse transfer prefix", current.transferPrefix())
                .text("returnPrefix", "Customer return prefix", current.returnPrefix())
                .text("subcontract", "Subcontract job prefix", current.subcontractPrefix());
        edit(f, d -> {
            var input = new SystemSettingsInput(
                    current.companyName(), current.companyContact(), current.reportHeader(),
                    current.defaultMaterialUnit(), current.defaultLowStockThreshold(),
                    current.defaultProductionLeadDays(),
                    d.text("order"), d.text("purchase"), d.text("production"),
                    d.text("cutting"), d.text("sewing"), d.text("quality"),
                    d.text("shipment"), d.text("transfer"), d.text("returnPrefix"),
                    d.text("subcontract"));
            load(() -> b.settings().update(s, input), () -> app.navigate("Settings"));
        });
    }
}
