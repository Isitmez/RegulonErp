package com.regulon.desktop;

import com.regulon.materials.domain.OrderRequirement;
import com.regulon.materials.domain.RequirementsOverview;
import com.regulon.materials.domain.RequirementsOverview.MaterialNeed;
import com.regulon.materials.domain.RequirementsOverview.OrderNeed;
import com.regulon.orders.domain.OrderStatus;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.FloorKit.*;
import static com.regulon.desktop.RegulonDesktop.*;

/**
 * Material requirements of every open order, covered in due-date order from stock and open purchases: orders at risk,
 * one order in detail with its lines and recipes, materials over all orders, and buying the shortages in one step.
 */
final class RequirementsScreens {
    private static final Preferences PREFS = Preferences.userNodeForPackage(RequirementsScreens.class);
    private final RegulonDesktop app;
    RequirementsScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Material Requirements", "What open orders still need, covered by due date from stock and open purchases.");
        var recipe = button("+ New recipe", "secondary", () -> new RecipeDialog(app).open(null, this::reload)); recipe.setId("mrp-recipe");
        var buy = button("Buy shortages", "primary", () -> app.run(() -> app.backend().requirements().overview(app.session()),
                overview -> new BuyShortagesDialog(app).open(shortages(overview.materials()), this::reload))); buy.setId("mrp-buy");
        visible(app.can(Permission.MANAGE_BOM), recipe); visible(app.can(Permission.MANAGE_PURCHASING), buy);
        app.headerActions(content, recipe, buy);
        app.run(() -> app.backend().requirements().overview(app.session()), overview -> render(content, overview));
    }

    private void reload() { app.navigate("Material Requirements"); }

    private void render(VBox content, RequirementsOverview overview) {
        var orders = overview.orders();
        long atRisk = orders.stream().filter(o -> o.materialsShort() > 0).count();
        long short_ = overview.materials().stream().filter(m -> m.shortage() > 0).count();
        long value = overview.materials().stream().mapToLong(m -> m.shortageValueMinor() == null ? 0 : m.shortageValueMinor()).sum();
        long missing = orders.stream().mapToLong(OrderNeed::linesWithoutRecipe).sum();
        content.getChildren().add(kpis(kpi("Open orders", Integer.toString(orders.size()), Display.number(orders.stream().mapToLong(OrderNeed::pieces).sum()) + " pcs still to cut"),
                kpi("Orders at risk", Long.toString(atRisk), "a material is not covered"),
                kpi("Materials short", Long.toString(short_), "after stock and open purchases"),
                kpi("Shortage value", Display.lira(value), "at current material cost"),
                kpi("Lines without recipe", Long.toString(missing), missing == 0 ? "every line can be calculated" : "need a recipe to be calculated")));
        content.getChildren().addAll(ordersPanel(orders), materialsPanel(overview.materials()));
    }

    // ------------------------------------------------------------------ orders

    private Node ordersPanel(List<OrderNeed> all) {
        var holder = new HBox(4); var group = views(holder, PREFS, List.of("At risk", "Confirmed", "All"));
        var table = new TableView<OrderNeed>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(fixed(col("Order", OrderNeed::orderNumber), 150));
        table.getColumns().add(fixed(col("Customer", OrderNeed::customer), 150));
        table.getColumns().add(fixed(chip("Status", o -> Display.status(o.status()), o -> o.status() == OrderStatus.DRAFT ? "state-draft" : "state-active"), 120));
        table.getColumns().add(fixed(col("Due", o -> due(o.due())), 100));
        table.getColumns().add(fixed(col("Pieces", o -> Display.number(o.pieces())), 80));
        table.getColumns().add(coverageColumn());
        table.getColumns().add(fixed(styled("Short", o -> o.materialsShort() == 0 ? "—" : o.materialsShort() + " of " + o.materials(), o -> o.materialsShort() > 0 ? "plan-late" : null), 90));
        table.getColumns().add(fixed(col("Shortage value", o -> o.shortageValueMinor() == 0 ? "—" : Display.lira(o.shortageValueMinor())), 120));
        table.getColumns().add(fixed(chip("Recipes", o -> o.linesWithoutRecipe() == 0 ? "OK" : o.linesWithoutRecipe() + " missing", o -> o.linesWithoutRecipe() == 0 ? "state-done" : "badge-risk"), 100));
        table.setPlaceholder(label("No open orders in this view.", "form-hint"));
        var detail = new VBox(12);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData();
            table.getItems().setAll(all.stream().filter(o -> switch (view) {
                case "At risk" -> o.materialsShort() > 0 || o.linesWithoutRecipe() > 0;
                case "Confirmed" -> o.status() != OrderStatus.DRAFT;
                default -> true; }).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(8, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        table.getSelectionModel().selectedItemProperty().addListener((o, a, order) -> {
            detail.getChildren().clear(); if (order == null) return;
            detail.getChildren().setAll(label("Loading " + order.orderNumber() + "…", "form-hint"));
            loadDetail(order.orderId(), Map.of(), detail);
        });
        filter.run();
        var box = new VBox(14, heading("Orders · " + all.size(), holder), note("Orders are served by priority: confirmed before draft, earliest due date first. "
                + "Stock goes to the first order that needs it, then open purchase orders; what is left is short."), table, detail);
        box.getStyleClass().add("panel");
        return box;
    }

    private static TableColumn<OrderNeed, String> coverageColumn() {
        var column = new TableColumn<OrderNeed, String>("Covered"); column.setSortable(false); column.setMinWidth(140); column.setPrefWidth(140);
        column.setCellValueFactory(row -> new javafx.beans.property.ReadOnlyStringWrapper(Integer.toString(row.getValue().coverageBp())));
        column.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty); setText(null);
                if (empty || value == null) { setGraphic(null); return; }
                double ratio = Integer.parseInt(value) / 10_000.0;
                var bar = Charts.bar(ratio, ratio >= 0.999 ? "meter-green" : ratio >= 0.5 ? "meter-blue" : "meter-violet"); bar.setPrefWidth(80); bar.setMaxWidth(80);
                var box = new HBox(8, bar, label(Math.round(ratio * 100) + "%", "grid-total")); box.setAlignment(Pos.CENTER_LEFT);
                setGraphic(box);
            }
        });
        return column;
    }

    private void loadDetail(long orderId, Map<Long, Long> recipes, VBox target) {
        app.run(() -> app.backend().requirements().order(app.session(), orderId, recipes), detail -> target.getChildren().setAll(orderDetail(detail, target)));
    }

    /** Lines with the recipe used for their unplanned pieces, and the order's materials with what covers them. */
    private Node orderDetail(OrderRequirement detail, VBox target) {
        var order = detail.order();
        var facts = new FlowPane(6, 6, label(order.customer(), "spec-chip"), label("Due " + date(order.due()), "spec-chip"),
                label(Display.number(order.pieces()) + " pcs still to cut", "spec-chip"), label(order.lines() + " line(s)", "spec-chip"));
        if (order.linesWithoutRecipe() > 0) facts.getChildren().add(label(order.linesWithoutRecipe() + " line(s) without recipe", "badge-risk"));

        // Lines: unplanned pieces use a recipe that can be switched to another version for this calculation.
        var choices = new LinkedHashMap<Long, ComboBox<OrderRequirement.Option>>();
        var lineGrid = new GridPane(); lineGrid.setHgap(18); lineGrid.setVgap(10);
        String[] heads = {"Product · size · colour", "Ordered", "In work orders", "Cut", "Recipe for unplanned pieces"};
        for (int i = 0; i < heads.length; i++) lineGrid.add(label(heads[i], "chart-head"), i, 0);
        int r = 1;
        for (var line : detail.lines()) {
            lineGrid.add(label(line.productCode() + " · " + line.size() + " · " + Display.title(line.colour()), "defect-name"), 0, r);
            lineGrid.add(label(Display.number(line.quantity()), "muted"), 1, r);
            lineGrid.add(label(line.planned() == 0 ? "—" : Display.number(line.planned()), "muted"), 2, r);
            lineGrid.add(label(line.cut() == 0 ? "—" : Display.number(line.cut()), "muted"), 3, r);
            Node recipe;
            if (line.unplanned() == 0) recipe = label("all pieces in work orders (their recipe snapshot)", "form-hint");
            else if (line.missingRecipe()) {
                var open = button("Create recipe", "secondary", () -> new RecipeDialog(app).open(line.variantId(), this::reload));
                var card = button("Product card", "secondary", () -> { app.catalog().openRecipe(line.productId()); app.navigate("Products"); });
                visible(app.can(Permission.MANAGE_BOM), open);
                recipe = new HBox(8, label("no recipe · " + Display.number(line.unplanned()) + " pcs", "badge-risk"), open, card);
                ((HBox) recipe).setAlignment(Pos.CENTER_LEFT);
            } else {
                var combo = new ComboBox<OrderRequirement.Option>(); combo.getItems().setAll(line.options()); combo.setConverter(converter(OrderRequirement.Option::version));
                combo.getItems().stream().filter(o -> Objects.equals(o.id(), line.bomVersionId())).findFirst().ifPresent(combo::setValue);
                choices.put(line.lineId(), combo);
                recipe = new HBox(8, combo, label(Display.number(line.unplanned()) + " pcs", "muted")); ((HBox) recipe).setAlignment(Pos.CENTER_LEFT);
            }
            lineGrid.add(recipe, 4, r++);
        }
        for (var combo : choices.values()) combo.valueProperty().addListener((o, a, b) -> {
            var picked = new LinkedHashMap<Long, Long>();
            choices.forEach((line, c) -> { if (c.getValue() != null) picked.put(line, c.getValue().id()); });
            loadDetail(order.orderId(), picked, target);
        });

        var materials = table(detail.materials(), wide(col("Material", (OrderRequirement.Material m) -> m.code() + " · " + m.name()), 230),
                col("Need", m -> qty(m.need(), m.unit())),
                col("From stock", m -> m.fromStock() == 0 ? "—" : qty(m.fromStock(), m.unit())),
                col("From purchases", m -> m.fromOrders() == 0 ? "—" : qty(m.fromOrders(), m.unit())),
                styled("Short", m -> m.shortage() == 0 ? "covered" : qty(m.shortage(), m.unit()), m -> m.shortage() > 0 ? "plan-late" : "plan-ok"),
                col("Value short", m -> m.shortageValueMinor() == null ? "—" : Display.lira(m.shortageValueMinor())),
                col("Source", m -> m.customerSupplied() ? "customer supplies · " + m.supplier() : m.supplier() == null ? "never bought" : "last: " + m.supplier()));
        materials.setPlaceholder(label("Nothing left to cover for this order.", "form-hint"));
        var companyShort = detail.materials().stream().filter(m -> m.shortage() > 0 && !m.customerSupplied()).map(m -> new BuyShortagesDialog.Shortage(m.materialId(), m.code(), m.name(),
                m.unit(), m.shortage(), m.supplierId(), m.supplier())).toList();
        var buy = button("Buy this order's shortages", "primary", () -> new BuyShortagesDialog(app).open(companyShort, this::reload));
        buy.setDisable(companyShort.isEmpty()); visible(app.can(Permission.MANAGE_PURCHASING), buy);
        boolean plannable = order.status() != OrderStatus.DRAFT && detail.lines().stream().anyMatch(l -> l.unplanned() > 0 && !l.missingRecipe());
        var plan = button("Plan production", "secondary", () -> new PlanOrderDialog(app).open(order.orderId()));
        plan.setDisable(!plannable); visible(app.can(Permission.MANAGE_PRODUCTION), plan);
        var actions = new FlowPane(8, 8, buy, plan);
        return new VBox(10, label(order.orderNumber().toUpperCase(Locale.ROOT) + " · " + Display.status(order.status()), "eyebrow"), facts,
                tabs(tab("Materials · " + detail.materials().size(), materials), tab("Lines & recipes · " + detail.lines().size(), new VBox(lineGrid) {{ setPrefHeight(70 + 36 * detail.lines().size()); setStyle("-fx-padding: 14 10 10 10;"); }})), actions);
    }

    // ------------------------------------------------------------------ materials

    private Node materialsPanel(List<MaterialNeed> all) {
        var holder = new HBox(4); var group = views(holder, PREFS.node("materials"), List.of("Short", "All"));
        var table = new TableView<MaterialNeed>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(fixed(col("Material", m -> m.code() + " · " + m.name()), 220));
        table.getColumns().add(fixed(col("Orders need", m -> qty(m.need(), m.unit())), 100));
        table.getColumns().add(fixed(col("In stock", m -> qty(m.available(), m.unit())), 90));
        table.getColumns().add(fixed(col("On order", m -> m.onOrder() == 0 ? "—" : qty(m.onOrder(), m.unit())), 90));
        table.getColumns().add(fixed(styled("Short", m -> m.shortage() == 0 ? "covered" : qty(m.shortage(), m.unit()), m -> m.shortage() > 0 ? "plan-late" : "plan-ok"), 90));
        table.getColumns().add(fixed(col("Value", m -> m.shortageValueMinor() == null ? "—" : Display.lira(m.shortageValueMinor())), 110));
        table.getColumns().add(fixed(col("First short due", m -> date(m.firstShortDue())), 100));
        table.getColumns().add(fixed(col("Orders short", m -> m.shortOrders().isEmpty() ? "—" : String.join(", ", m.shortOrders())), 130));
        table.getColumns().add(fixed(col("Last supplier", m -> m.supplier() == null ? "—" : m.supplier()), 110));
        table.setPlaceholder(label("No material is needed by open orders.", "form-hint"));
        Runnable filter = () -> {
            boolean onlyShort = group.getSelectedToggle().getUserData().equals("Short");
            table.getItems().setAll(all.stream().filter(m -> !onlyShort || m.shortage() > 0).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(10, table.getItems().size())));
        };
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b != null) filter.run(); });
        filter.run();
        var box = new VBox(14, heading("Materials for open orders · " + all.size(), holder), table);
        box.getStyleClass().add("panel");
        return box;
    }

    static List<BuyShortagesDialog.Shortage> shortages(List<MaterialNeed> materials) {
        return materials.stream().filter(m -> m.shortage() > 0)
                .map(m -> new BuyShortagesDialog.Shortage(m.materialId(), m.code(), m.name(), m.unit(), m.shortage(), m.supplierId(), m.supplier())).toList();
    }
}
