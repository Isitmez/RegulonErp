package com.regulon.desktop;

import com.regulon.inventory.domain.Material;
import com.regulon.pricing.domain.Currency;
import com.regulon.pricing.domain.Money;
import com.regulon.purchasing.domain.*;
import com.regulon.purchasing.domain.PurchasingOverview.PurchaseRow;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.prefs.Preferences;
import static com.regulon.desktop.RegulonDesktop.*;

/** Purchasing: suggestions from production needs, purchase orders with value, expected dates and receipt progress. */
final class PurchaseScreens {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final Preferences PREFS = Preferences.userNodeForPackage(PurchaseScreens.class).node("purchasing"); // own node: screens must not share the "view" key
    private final RegulonDesktop app;
    PurchaseScreens(RegulonDesktop app) { this.app = app; }

    void show() {
        var content = app.page("Purchasing", "Buy what production needs: suggestions from open work orders, purchase orders in any currency and roll-by-roll receipts.");
        var create = button("+ New purchase order", "primary", () -> new PurchaseOrderDialog(app).open(this::reload)); create.setId("po-new");
        create.setVisible(app.can(Permission.MANAGE_PURCHASING)); create.setManaged(create.isVisible());
        app.headerActions(content, create);
        app.run(() -> app.backend().purchasing().overview(app.session()), overview -> render(content, overview));
    }

    private void reload() { app.navigate("Purchasing"); }

    private void render(VBox content, PurchasingOverview overview) {
        var today = LocalDate.now(); var orders = overview.orders();
        var open = orders.stream().filter(PurchaseRow::open).toList();
        long openValue = open.stream().mapToLong(r -> r.value().totalBaseMinor() == null ? 0 : r.value().totalBaseMinor()).sum();
        long thisWeek = open.stream().filter(r -> r.expected() != null && !r.expected().isBefore(today) && !r.expected().isAfter(today.plusDays(7))).count();
        long late = open.stream().filter(r -> r.late(today)).count();
        long drafts = orders.stream().filter(r -> r.order().status() == PurchaseStatus.DRAFT).count();
        var kpis = new HBox(14, kpi("Open orders", Integer.toString(open.size()), drafts + " draft(s) to place"), kpi("Open value", Display.lira(openValue), "at the order rates"),
                kpi("Expected this week", Long.toString(thisWeek), "deliveries due in 7 days"), kpi("Late", Long.toString(late), "past the expected date"),
                kpi("To buy", Integer.toString(overview.suggestions().size()), "materials short for production"));
        kpis.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        content.getChildren().add(kpis);
        if (!overview.suggestions().isEmpty()) content.getChildren().add(suggestionsPanel(overview.suggestions()));
        content.getChildren().add(ordersPanel(orders));
    }

    private Node suggestionsPanel(List<PurchaseSuggestion> suggestions) {
        var table = table(suggestions, col("Material", s -> s.code() + " · " + s.name()), col("Needed", s -> Display.quantity(s.needed())),
                col("In stock", s -> Display.quantity(s.available())), col("On order", s -> Display.quantity(s.onOrder())),
                col("Short", s -> Display.quantity(s.shortage()) + " " + PurchaseOrderDialog.unitName(s.unit())), col("Last supplier", s -> s.supplier() == null ? "—" : s.supplier()));
        var review = button("Review & create orders  →", "primary", () -> new SuggestionsDialog(app).open(this::reload)); review.setId("po-suggestions");
        review.setVisible(app.can(Permission.MANAGE_PURCHASING)); review.setManaged(review.isVisible());
        return panel("Suggested purchases · " + suggestions.size(), note("Open work orders need more of these materials than company stock and open purchase orders cover."), table, review);
    }

    private Node ordersPanel(List<PurchaseRow> all) {
        var group = new ToggleGroup(); var views = new HBox(4); views.getStyleClass().add("view-switch");
        for (var option : List.of("Active", "Received", "All")) { var t = new ToggleButton(option); t.setToggleGroup(group); t.setUserData(option); t.getStyleClass().add("view-toggle"); views.getChildren().add(t); }
        var today = LocalDate.now();
        var table = new TableView<PurchaseRow>(); table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN); table.setFixedCellSize(47);
        table.getColumns().add(col("Order", r -> r.order().orderNumber()));
        table.getColumns().add(col("Supplier", PurchaseRow::supplier));
        table.getColumns().add(statusColumn());
        table.getColumns().add(col("Expected", r -> r.expected() == null ? "—" : DATE.format(r.expected()) + (r.late(today) ? "  · late" : "")));
        table.getColumns().add(col("Total", r -> r.value().unitPrices().isEmpty() ? "Not priced" : Display.money(r.value().totalMinor(), r.value().currency())));
        table.getColumns().add(col("In TRY", r -> r.value().unitPrices().isEmpty() ? "—" : Display.lira(r.value().totalBaseMinor())));
        table.getColumns().add(col("Received", r -> r.ordered() == 0 ? "—" : Math.round(r.received() * 100.0 / r.ordered()) + "%"));
        table.setPlaceholder(label("No purchase orders in this view.", "form-hint"));
        var detail = new VBox(8);
        Runnable filter = () -> {
            var view = (String) group.getSelectedToggle().getUserData();
            try { PREFS.put("view", view); } catch (RuntimeException ignored) { /* optional preference */ }
            table.getItems().setAll(all.stream().filter(r -> switch (view) {
                case "Active" -> r.order().status() == PurchaseStatus.DRAFT || r.open();
                case "Received" -> r.order().status() == PurchaseStatus.RECEIVED;
                default -> true; }).toList());
            table.setPrefHeight(52 + 47 * Math.max(3, Math.min(8, table.getItems().size())));
            if (!table.getItems().isEmpty()) table.getSelectionModel().selectFirst(); else detail.getChildren().clear();
        };
        String remembered = "Active";
        try { remembered = PREFS.get("view", remembered); } catch (RuntimeException ignored) { /* default view */ }
        for (var toggle : group.getToggles()) if (toggle.getUserData().equals(remembered)) group.selectToggle(toggle);
        if (group.getSelectedToggle() == null) group.selectToggle(group.getToggles().getFirst());
        group.selectedToggleProperty().addListener((o, a, b) -> { if (b == null) group.selectToggle(a); else filter.run(); });

        var placeOrder = action("Place order", r -> r.order().status() == PurchaseStatus.DRAFT && !r.order().lines().isEmpty(),
                r -> app.run(() -> app.backend().purchasing().placeOrder(app.session(), r.order().id()), o -> { app.showNotice(o.orderNumber() + " placed."); reload(); }), table);
        placeOrder.setId("po-place");
        var receive = action("Receive goods", PurchaseRow::open, r -> new ReceiveDialog(app).open(r.order().id(), this::reload), table); receive.setId("po-receive");
        var edit = action("Prices & currency", r -> r.order().status() == PurchaseStatus.DRAFT, this::editDraft, table);
        var expected = action("Expected date", r -> r.order().status() == PurchaseStatus.DRAFT || r.open(), r -> new EntryForm(app.window(), "Expected delivery - " + r.order().orderNumber())
                .date("date", "Expected delivery", r.expected() == null ? LocalDate.now().plusDays(7) : r.expected()).show().ifPresent(v -> {
                    var date = v.date("date"); app.run(() -> { app.backend().purchasing().setExpected(app.session(), r.order().id(), date); return true; }, ignored -> reload()); }), table);
        var cancel = action("Cancel", r -> (r.order().status() == PurchaseStatus.DRAFT || r.order().status() == PurchaseStatus.ORDERED) && r.received() == 0,
                r -> app.run(() -> app.backend().purchasing().cancel(app.session(), r.order().id()), o -> { app.showNotice(o.orderNumber() + " cancelled."); reload(); }), table);
        for (var b : List.of(placeOrder, receive, edit, expected, cancel)) { b.setVisible(app.can(Permission.MANAGE_PURCHASING)); b.setManaged(b.isVisible()); }
        placeOrder.getStyleClass().remove("secondary"); placeOrder.getStyleClass().add("primary");
        table.getSelectionModel().selectedItemProperty().addListener((o, a, row) -> { detail.getChildren().clear(); if (row != null) showLines(row, detail); });
        filter.run();
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS);
        var head = new HBox(10, label("Purchase orders", "section-title"), space, views); head.setAlignment(Pos.CENTER_LEFT);
        var box = new VBox(14, head, FloorKit.actions(placeOrder, receive, edit, expected, cancel), table, detail); box.getStyleClass().add("panel");
        return box;
    }

    private void showLines(PurchaseRow row, VBox target) {
        app.run(() -> { var names = new HashMap<Long, Material>(); for (var line : row.order().lines()) names.computeIfAbsent(line.materialId(), id -> app.backend().materials().get(app.session(), id)); return names; }, names -> {
            var lines = table(row.order().lines(), col("Material", l -> names.get(l.materialId()).code() + " · " + names.get(l.materialId()).name()),
                    col("Ordered", l -> Display.quantity(l.quantity()) + " " + PurchaseOrderDialog.unitName(names.get(l.materialId()).unit())),
                    col("Received", l -> Display.quantity(l.receivedQuantity())), col("Open", l -> Display.quantity(l.quantity() - l.receivedQuantity())),
                    col("Unit price", l -> row.value().unitPrices().containsKey(l.id()) ? Display.money(row.value().unitPrices().get(l.id()), row.value().currency()) : "—"),
                    col("Line total", l -> row.value().unitPrices().containsKey(l.id()) ? Display.money(Money.lineTotal(l.quantity(), row.value().unitPrices().get(l.id())), row.value().currency()) : "—"));
            var facts = new FlowPane(6, 6, label(row.value().currency() + (row.value().currency().equals(Money.BASE) ? "" : row.value().rateLocked() ? " · rate locked ₺" + Display.rate(row.value().rateMicros()) : " · today ₺" + Display.rate(row.value().rateMicros())), "spec-chip"));
            if (row.expected() != null) facts.getChildren().add(label("Expected " + DATE.format(row.expected()), "spec-chip"));
            target.getChildren().setAll(label(row.order().orderNumber().toUpperCase(Locale.ROOT) + " LINES", "eyebrow"), facts, lines);
        });
    }

    private void editDraft(PurchaseRow row) {
        app.run(() -> { var names = new HashMap<Long, Material>(); for (var line : row.order().lines()) names.computeIfAbsent(line.materialId(), id -> app.backend().materials().get(app.session(), id));
            return Map.entry(names, app.backend().currencies().currencies(app.session())); }, data -> {
            var currencies = new ArrayList<>(data.getValue()); currencies.sort(Comparator.comparing(c -> !c.code().equals(row.value().currency())));
            var form = new EntryForm(app.window(), "Prices - " + row.order().orderNumber()).pick("currency", "Order currency", currencies, c -> c.code() + " · " + c.name())
                    .note("Unit price per metre, kilogram or piece. Leave blank to keep a line unpriced.");
            for (var line : row.order().lines()) { var m = data.getKey().get(line.materialId());
                form.text("p-" + line.id(), m.code() + " · per " + PurchaseOrderDialog.unitName(m.unit()), Display.amountText(row.value().unitPrices().get(line.id()))); }
            form.show().ifPresent(v -> {
                try {
                    String code = v.choice("currency", Currency.class).code(); var prices = new LinkedHashMap<Long, Long>();
                    for (var line : row.order().lines()) { Long p = Display.minor(v.text("p-" + line.id())); if (p != null) prices.put(line.id(), p); }
                    app.run(() -> { var b = app.backend(); b.purchasing().setCurrency(app.session(), row.order().id(), code);
                        prices.forEach((line, price) -> b.purchasing().setLinePrice(app.session(), row.order().id(), line, price)); return true; }, ignored -> reload());
                } catch (RuntimeException invalid) { app.showNotice("Prices need up to two decimals and no thousands separators."); }
            });
        });
    }

    private Button action(String title, java.util.function.Predicate<PurchaseRow> allowed, java.util.function.Consumer<PurchaseRow> work, TableView<PurchaseRow> table) {
        var b = button(title, "secondary", () -> { var row = table.getSelectionModel().getSelectedItem(); if (row != null) work.accept(row); });
        b.disableProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(() -> table.getSelectionModel().getSelectedItem() == null
                || !allowed.test(table.getSelectionModel().getSelectedItem()), table.getSelectionModel().selectedItemProperty()));
        return b;
    }

    private static TableColumn<PurchaseRow, String> statusColumn() {
        var column = new TableColumn<PurchaseRow, String>("Status"); column.setSortable(false); column.setMinWidth(140);
        column.setCellValueFactory(row -> new javafx.beans.property.ReadOnlyStringWrapper(row.getValue().order().status().name()));
        column.setCellFactory(ignored -> new TableCell<>() {
            @Override protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty); setText(null);
                if (empty || value == null) { setGraphic(null); return; }
                var status = PurchaseStatus.valueOf(value);
                var chip = label(Display.status(status), "status-chip");
                chip.getStyleClass().add(switch (status) { case RECEIVED -> "state-done"; case CANCELLED -> "state-cancelled"; case DRAFT -> "state-draft"; default -> "state-active"; });
                setGraphic(chip);
            }
        });
        return column;
    }

    private static VBox kpi(String title, String value, String caption) {
        var box = new VBox(8, label(title, "muted"), label(value, "stat-value"), label(caption, "form-hint")); box.getStyleClass().add("stat-tile"); box.setMaxWidth(Double.MAX_VALUE); return box;
    }
}
