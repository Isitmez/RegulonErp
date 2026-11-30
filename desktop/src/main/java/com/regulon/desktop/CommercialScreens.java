package com.regulon.desktop;

import com.regulon.common.domain.RegulonException;
import com.regulon.customers.domain.Customer;
import com.regulon.inventory.domain.Material;
import com.regulon.inventory.domain.Warehouse;
import com.regulon.masterdata.domain.Color;
import com.regulon.pricing.domain.*;
import com.regulon.pricing.domain.Currency;
import com.regulon.products.domain.Product;
import com.regulon.security.domain.Permission;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.*;
import javafx.scene.layout.*;
import java.time.LocalDate;
import java.util.*;
import static com.regulon.desktop.RegulonDesktop.*;

/** Currencies, price lists, margins, bulk pricing, order profitability, material colour/cost and customer warehouses. */
final class CommercialScreens {
    private final RegulonDesktop app;
    CommercialScreens(RegulonDesktop app) { this.app = app; }

    // ------------------------------------------------------------------ product card: pricing tab

    private record PricingData(PricingSheet sheet, List<Currency> currencies) { }

    /** Product card tab: price list, today's rate, tier margins and per-variant cost breakdown. */
    Node pricingTab(Product product, Map<Long, Material> materials, Runnable reload) {
        var box = new VBox(12, label("PRICE LIST, COST AND MARGIN", "product-section-caption"), hint("Loading pricing..."));
        app.run(() -> new PricingData(app.backend().pricing().sheet(app.session(), product.id()), app.backend().currencies().currencies(app.session())), data -> {
            box.getChildren().remove(1, box.getChildren().size());
            var sheet = data.sheet(); var pricing = sheet.pricing();
            if (pricing == null) box.getChildren().add(hint("No price list yet. Add quantity tiers to see margins per size."));
            else {
                var chips = new FlowPane(6, 6);
                String labour = sheet.routingSamMilli() == null ? "Labour " + Display.lira(pricing.labourCostMinor()) + " / pc"
                        : "Labour " + Display.lira(sheet.routingLabourMinor()) + " / pc from " + Display.quantity(sheet.routingSamMilli()) + " min";
                for (String chip : List.of("Currency " + pricing.currency(), labour,
                        "Overhead " + Display.margin(pricing.overheadBp()), "Target margin " + Display.margin(pricing.targetMarginBp())))
                    chips.getChildren().add(label(chip, "spec-chip"));
                box.getChildren().add(chips);
                if (!pricing.currency().equals(Money.BASE)) box.getChildren().add(sheet.rateMicros() == null
                        ? note("No " + pricing.currency() + " rate for today. Add one under Master Data → Currencies to see margins.")
                        : hint("Today's rate: 1 " + pricing.currency() + " = ₺" + Display.rate(sheet.rateMicros())));
                var tiers = table(sheet.tiers(), col("From qty", t -> Display.number(t.minQuantity()) + "+"),
                        col("Unit price", t -> Display.money(t.unitPriceMinor(), pricing.currency())),
                        col("In TRY", t -> Display.lira(t.priceBaseMinor())),
                        col("Margin", t -> t.minMarginBp() == null ? "—" : t.minMarginBp().equals(t.maxMarginBp())
                                ? Display.margin(t.minMarginBp()) : Display.margin(t.minMarginBp()) + " – " + Display.margin(t.maxMarginBp())));
                tiers.setFixedCellSize(36); tiers.setPrefHeight(40 + 36 * Math.max(1, sheet.tiers().size()));
                box.getChildren().addAll(label("QUANTITY BREAKS", "eyebrow"), tiers);
                if (sheet.suggestedPriceMinor() != null) {
                    var apply = button("Apply " + Display.money(sheet.suggestedPriceMinor(), pricing.currency()) + " (target margin)", "secondary", () ->
                            app.run(() -> app.backend().pricing().bulkReprice(app.session(), List.of(product.id()), new BulkPriceRule.TargetMargin(pricing.targetMarginBp())),
                                    result -> { app.showNotice(result.updated().isEmpty() ? "Price list unchanged: " + result.skipped().get(product.id()) : "Price list updated from the target margin."); reload.run(); }));
                    permitted(apply, Permission.MANAGE_COSTING);
                    box.getChildren().add(new VBox(6, hint("A " + Display.margin(pricing.targetMarginBp()) + " margin on the most expensive size needs "
                            + Display.money(sheet.suggestedPriceMinor(), pricing.currency()) + " at quantity 1. Other breaks keep their ratio."), apply));
                }
            }
            Long firstTierBase = sheet.tiers().isEmpty() ? null : sheet.tiers().getFirst().priceBaseMinor();
            var variants = table(sheet.variants(), col("Variant", v -> v.size() + " / " + v.color()),
                    col("Materials", v -> Display.lira(v.materialMinor())), col("Labour+OH", v -> Display.lira(v.labourMinor() + v.overheadMinor())),
                    col("Unit cost", v -> v.complete() ? Display.lira(v.totalMinor()) : missing(v, materials)),
                    col("Margin", v -> v.complete() && firstTierBase != null ? Display.margin(Money.marginBp(firstTierBase, v.totalMinor())) : "—"));
            variants.setFixedCellSize(36); variants.setPrefHeight(40 + 36 * Math.min(8, Math.max(1, sheet.variants().size())));
            box.getChildren().addAll(label("UNIT COST PER VARIANT (LATEST RECIPE, TRY)", "eyebrow"),
                    sheet.variants().isEmpty() ? hint("Create variants and recipes to calculate costs.") : variants);
            var edit = button(pricing == null ? "Create price list" : "Edit price list", "primary", () -> priceListEditor(product, pricing, data.currencies(), sheet.routingSamMilli() != null, reload));
            permitted(edit, Permission.MANAGE_COSTING); edit.setMaxWidth(Double.MAX_VALUE);
            box.getChildren().add(edit);
        });
        var scroll = new ScrollPane(box); scroll.setFitToWidth(true); scroll.getStyleClass().add("card-scroll"); box.setStyle("-fx-padding: 12 4 12 4;");
        return scroll;
    }

    private static String missing(VariantCost cost, Map<Long, Material> materials) {
        if (cost.bomVersionId() == null) return "No recipe";
        return "Missing cost: " + String.join(", ", cost.missingMaterialIds().stream().map(id -> materials.containsKey(id) ? materials.get(id).code() : "#" + id).toList());
    }

    private final class TierRow { final TextField quantity = new TextField(); final TextField price = new TextField(); HBox node; }

    private void priceListEditor(Product product, ProductPricing current, List<Currency> currencies, boolean labourFromOperations, Runnable reload) {
        var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Price list - " + product.name());
        dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
        var save = new ButtonType("Save price list", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, ButtonType.CANCEL);
        var currency = new ComboBox<Currency>(); currency.getItems().setAll(currencies); currency.setConverter(converter(c -> c.code() + " · " + c.name()));
        currency.setValue(currencies.stream().filter(c -> c.code().equals(current == null ? "USD" : current.currency())).findFirst().orElse(currencies.getFirst()));
        var labour = new TextField(current == null ? "" : Display.amountText(current.labourCostMinor())); labour.setPromptText("₺ per piece");
        if (labourFromOperations) { labour.setDisable(true); labour.setTooltip(new Tooltip("Labour comes from the product's sewing operations (Operations tab).")); }
        var overhead = new TextField(current == null ? "" : Display.percentText(current.overheadBp())); overhead.setPromptText("%");
        var target = new TextField(current == null ? "" : Display.percentText(current.targetMarginBp())); target.setPromptText("% (optional)");
        var rows = new ArrayList<TierRow>(); var tierBox = new VBox(8);
        java.util.function.BiConsumer<Long, Long> addTier = (quantity, price) -> {
            var row = new TierRow(); row.quantity.setPrefWidth(110); row.quantity.setPromptText("from qty"); row.price.setPrefWidth(130); row.price.setPromptText("unit price");
            if (quantity != null) row.quantity.setText(Long.toString(quantity));
            if (price != null) row.price.setText(Display.amountText(price));
            var remove = new Button("✕"); remove.getStyleClass().add("secondary");
            remove.setStyle("-fx-min-width: 36px; -fx-pref-width: 36px; -fx-max-width: 36px; -fx-padding: 6 0 6 0;");
            row.node = new HBox(8, label("From", "field-label"), row.quantity, label("pcs at", "field-label"), row.price, remove); row.node.setAlignment(Pos.CENTER_LEFT);
            remove.setOnAction(e -> { rows.remove(row); tierBox.getChildren().remove(row.node); });
            rows.add(row); tierBox.getChildren().add(row.node);
        };
        if (current == null) { addTier.accept(1L, null); addTier.accept(500L, null); addTier.accept(1000L, null); }
        else current.tiers().forEach(t -> addTier.accept(t.minQuantity(), t.unitPriceMinor()));
        var grid = new GridPane(); grid.setHgap(14); grid.setVgap(10);
        int r = 0;
        grid.add(label("Price list currency", "field-label"), 0, r); grid.add(currency, 1, r++);
        grid.add(label(labourFromOperations ? "Labour per piece (from operations)" : "Labour per piece (TRY)", "field-label"), 0, r); grid.add(labour, 1, r++);
        grid.add(label("Overhead (% of materials + labour)", "field-label"), 0, r); grid.add(overhead, 1, r++);
        grid.add(label("Target margin (%)", "field-label"), 0, r); grid.add(target, 1, r);
        var error = label("", "error"); error.setWrapText(true);
        var content = new VBox(12, grid, label("QUANTITY BREAKS (UNIT PRICE IN LIST CURRENCY)", "eyebrow"), tierBox,
                button("+ Break", "secondary", () -> addTier.accept(null, null)),
                hint("The tier for an order is chosen by the total quantity of this product in that order. A break at quantity 1 is required."), error);
        content.setStyle("-fx-padding: 20;"); content.setPrefWidth(600);
        dialog.getDialogPane().setContent(new ScrollPane(content) {{ setFitToWidth(true); setPrefViewportHeight(460); }});
        dialog.setResizable(true);
        ProductPricing[] built = {null};
        dialog.getDialogPane().lookupButton(save).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            try {
                var tiers = new ArrayList<PriceTier>();
                for (var row : rows) {
                    Integer quantity = Display.whole(row.quantity.getText());
                    Long price = Display.minor(row.price.getText());
                    if (quantity == null || price == null) throw new IllegalArgumentException("Enter a quantity and a price for every break, or remove the row.");
                    tiers.add(new PriceTier(quantity, price));
                }
                Long labourMinor = Display.minor(labour.getText()); Integer overheadBp = Display.basisPoints(overhead.getText(), false);
                built[0] = new ProductPricing(product.id(), currency.getValue().code(), labourMinor == null ? 0 : labourMinor,
                        overheadBp == null ? 0 : overheadBp, Display.basisPoints(target.getText(), false), tiers);
            } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
        });
        if (dialog.showAndWait().orElse(null) != save) return;
        var pricing = built[0];
        app.run(() -> app.backend().pricing().savePricing(app.session(), pricing), saved -> { app.showNotice("Price list saved."); reload.run(); });
    }

    // ------------------------------------------------------------------ bulk pricing

    private record BulkData(List<Product> products, Map<Long, ProductPricing> pricings) { }

    void bulkPricing(Runnable refresh) {
        app.run(() -> new BulkData(DesktopQueries.all((l, o) -> app.backend().products().list(app.session(), l, o)), app.backend().pricing().pricings(app.session())), data -> {
            var dialog = new Dialog<ButtonType>(); dialog.initOwner(app.window()); dialog.setTitle("Bulk pricing");
            dialog.getDialogPane().getStylesheets().add(getClass().getResource("regulon.css").toExternalForm());
            var apply = new ButtonType("Apply", ButtonBar.ButtonData.OK_DONE);
            dialog.getDialogPane().getButtonTypes().addAll(apply, ButtonType.CANCEL);
            var checks = new LinkedHashMap<Product, CheckBox>(); var list = new VBox(6);
            for (var product : data.products()) {
                var pricing = data.pricings().get(product.id());
                var check = new CheckBox(product.code() + " · " + product.name() + (pricing == null ? "  (no price list)" : "  · " + pricing.currency() + " " + Display.amountText(pricing.basePrice())));
                check.setSelected(pricing != null); check.setDisable(pricing == null);
                checks.put(product, check); list.getChildren().add(check);
            }
            var mode = new ToggleGroup();
            var margin = new RadioButton("Price from target margin"); margin.setToggleGroup(mode); margin.setSelected(true);
            var change = new RadioButton("Change prices by percentage"); change.setToggleGroup(mode);
            var value = new TextField(); value.setPromptText("e.g. 35 or -5"); value.setPrefWidth(120);
            var error = label("", "error"); error.setWrapText(true);
            var content = new VBox(12, label("PRODUCTS", "eyebrow"), new ScrollPane(list) {{ setFitToWidth(true); setPrefViewportHeight(220); }},
                    label("RULE", "eyebrow"), margin, change, new HBox(10, label("Percentage", "field-label"), value),
                    hint("Target margin sets the quantity-1 price so the most expensive size reaches the margin; other breaks keep their ratio. "
                            + "Products with missing recipes, material costs or exchange rates are skipped and listed."), error);
            content.setStyle("-fx-padding: 20;"); content.setPrefWidth(560);
            dialog.getDialogPane().setContent(content);
            BulkPriceRule[] rule = {null}; List<Long> selected = new ArrayList<>();
            dialog.getDialogPane().lookupButton(apply).addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
                try {
                    selected.clear(); checks.forEach((product, check) -> { if (check.isSelected()) selected.add(product.id()); });
                    if (selected.isEmpty()) throw new IllegalArgumentException("Select at least one product with a price list.");
                    Integer bp = Display.basisPoints(value.getText(), change.isSelected());
                    if (bp == null) throw new IllegalArgumentException("Enter a percentage.");
                    rule[0] = margin.isSelected() ? new BulkPriceRule.TargetMargin(bp) : new BulkPriceRule.PercentChange(bp);
                } catch (RegulonException | IllegalArgumentException invalid) { error.setText(invalid.getMessage()); event.consume(); }
            });
            if (dialog.showAndWait().orElse(null) != apply) return;
            var names = new HashMap<Long, String>(); data.products().forEach(p -> names.put(p.id(), p.code()));
            app.run(() -> app.backend().pricing().bulkReprice(app.session(), selected, rule[0]), result -> {
                if (!result.skipped().isEmpty()) {
                    var text = new StringBuilder();
                    result.skipped().forEach((id, reason) -> text.append(names.getOrDefault(id, "#" + id)).append(": ").append(reason).append('\n'));
                    var alert = new Alert(Alert.AlertType.INFORMATION, text.toString().strip(), ButtonType.OK);
                    alert.setHeaderText(result.updated().size() + " price list(s) updated, " + result.skipped().size() + " skipped"); alert.initOwner(app.window()); alert.showAndWait();
                } else app.showNotice(result.updated().size() + " price list(s) updated.");
                refresh.run();
            });
        });
    }

    // ------------------------------------------------------------------ order profitability

    /** Order detail tab: prices per line, revenue, cost and margin in TRY. */
    Node orderPricing(long orderId) {
        var box = new VBox(14, label("Loading prices...", "muted"));
        app.run(() -> app.backend().pricing().orderProfit(app.session(), orderId), profit -> {
            var metrics = new HBox(14, money("Revenue", profit.revenueBaseMinor()), money("Cost", profit.costBaseMinor()), percent("Margin", profit.marginBp()));
            metrics.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
            var lines = table(profit.lines(), col("SKU", OrderProfitLine::sku), col("Qty", l -> Display.number(l.quantity())),
                    col("Unit price", l -> l.unitPriceMinor() == null ? "No price list" : Display.money(l.unitPriceMinor(), l.currency())),
                    col("Line total", l -> l.lineTotalMinor() == null ? "—" : Display.money(l.lineTotalMinor(), l.currency())),
                    col("Revenue (TRY)", l -> Display.lira(l.revenueBaseMinor())), col("Unit cost", l -> Display.lira(l.unitCostMinor())),
                    col("Margin", l -> Display.margin(l.marginBp())));
            var quote = button("Quotation PDF", "primary", () -> quotation(orderId));
            quote.setDisable(profit.lines().stream().noneMatch(l -> l.unitPriceMinor() != null));
            box.getChildren().setAll(new HBox(10, quote, label("A4 quotation with styles, size breakdown, prices and totals for the customer.", "form-hint")),
                    metrics, panel("Prices and margin per line", lines, note((profit.locked()
                    ? "Exchange rates and unit costs were frozen when the order was confirmed."
                    : "Draft: prices follow the quantity breaks and today's rates; they are frozen on confirmation.")
                    + (profit.complete() ? "" : " Lines without a price list, rate or complete cost are excluded from the totals.")
                    + " Fabric the customer supplied from their own warehouse is not costed.")));
        });
        return box;
    }

    // ------------------------------------------------------------------ quotation PDF

    private void quotation(long orderId) {
        var chooser = new javafx.stage.FileChooser(); chooser.setTitle("Save quotation");
        chooser.getExtensionFilters().add(new javafx.stage.FileChooser.ExtensionFilter("PDF document", "*.pdf"));
        chooser.setInitialFileName("quotation-" + orderId + ".pdf");
        var file = chooser.showSaveDialog(app.window());
        if (file == null) return;
        app.run(() -> { var quote = buildQuote(orderId); QuotationPdf.write(file.toPath(), quote); return quote; },
                quote -> app.showNotice("Quotation saved: " + file.getName() + " (" + quote.lines().size() + " line(s))."));
    }

    /** Groups priced order lines by style, colour and price, listing the size breakdown in size-set order. */
    QuotationPdf.Quote buildQuote(long orderId) {
        var b = app.backend(); var s = app.session();
        var order = b.orders().get(s, orderId);
        var profit = b.pricing().orderProfit(s, orderId);
        var specs = b.products().specs(s); var sizeSets = b.referenceData().sizeSets(s);
        record Key(long product, String colour, String currency, long price) { }
        var groups = new LinkedHashMap<Key, LinkedHashMap<String, Long>>();
        var products = new HashMap<Long, Product>();
        int unpriced = 0;
        for (var line : profit.lines()) {
            if (line.unitPriceMinor() == null) { unpriced++; continue; }
            var variant = b.products().getVariant(s, line.variantId());
            products.computeIfAbsent(variant.productId(), id -> b.products().get(s, id));
            groups.computeIfAbsent(new Key(variant.productId(), variant.color(), line.currency(), line.unitPriceMinor()), k -> new LinkedHashMap<>())
                    .merge(variant.size(), line.quantity(), Long::sum);
        }
        var lines = new ArrayList<QuotationPdf.Line>(); var totals = new TreeMap<String, Long>();
        for (var entry : groups.entrySet()) {
            var key = entry.getKey(); var product = products.get(key.product());
            var spec = specs.get(key.product());
            var order_ = spec == null || spec.sizeSetId() == null ? List.<String>of()
                    : sizeSets.stream().filter(z -> z.id() == spec.sizeSetId()).findFirst().map(z -> z.sizes()).orElse(List.of());
            var sizes = new ArrayList<>(entry.getValue().keySet());
            sizes.sort(Comparator.comparingInt(size -> order_.indexOf(size) < 0 ? 999 : order_.indexOf(size)));
            long quantity = entry.getValue().values().stream().mapToLong(Long::longValue).sum();
            long amount = key.price() * quantity;
            lines.add(new QuotationPdf.Line(product.name(), product.code(), Display.title(key.colour()),
                    String.join(" · ", sizes.stream().map(size -> size + " " + Display.number(entry.getValue().get(size))).toList()),
                    quantity, key.currency(), key.price(), amount));
            totals.merge(key.currency(), amount, Long::sum);
        }
        boolean allConverted = profit.lines().stream().filter(l -> l.unitPriceMinor() != null).allMatch(l -> l.revenueBaseMinor() != null);
        Long base = allConverted ? profit.lines().stream().filter(l -> l.revenueBaseMinor() != null).mapToLong(OrderProfitLine::revenueBaseMinor).sum() : null;
        var rates = new ArrayList<String>();
        for (var currency : totals.keySet()) if (!currency.equals(Money.BASE))
            b.currencies().rateOn(s, currency, LocalDate.now()).ifPresent(rate -> rates.add("1 " + currency + " = ₺" + Display.rate(rate)));
        String ratesNote = rates.isEmpty() ? null : (profit.locked() ? "TRY at the rates fixed on confirmation; today " : "TRY at today's rates: ") + String.join(" · ", rates);
        var notes = new ArrayList<>(List.of("Prices are per piece and exclude VAT.",
                "Quantity breaks apply to the total quantity of each style in this order.",
                "This quotation is valid for 15 days from its date."));
        if (unpriced > 0) notes.add(unpriced + " order line(s) without a price list are not included.");
        var customer = b.customers().get(s, order.customerId()).name();
        return new QuotationPdf.Quote(order.orderNumber(), customer, LocalDate.now(), 15, lines, totals, base, ratesNote, notes);
    }

    // ------------------------------------------------------------------ dashboard: commercial row

    private record DashboardData(CommercialSummary month, Map<String, Long> rates) { }

    /** Home screen row: this month's revenue, margin, draft pipeline, today's rates and top styles. */
    Node dashboardRow() {
        var box = new VBox(16);
        var today = LocalDate.now();
        app.run(() -> new DashboardData(app.backend().pricing().commercialSummary(app.session(), today.withDayOfMonth(1), today),
                app.backend().currencies().todaysRates(app.session())), data -> {
            var month = data.month();
            var revenue = card("Revenue this month", Display.lira(month.revenueBaseMinor()), month.confirmedOrders() + " confirmed order(s)", "kpi-blue", "Orders", null);
            var margin = card("Average margin", Display.margin(month.marginBp()), "on " + Display.lira(month.costedRevenueBaseMinor()) + " costed sales", "kpi-green", "Products",
                    month.marginBp() == null ? null : Charts.ring(Math.max(0, month.marginBp()) / 10_000.0, 46, "arc-green"));
            var pipeline = card("Draft pipeline", Display.lira(month.draftValueBaseMinor()), month.draftOrders() + " draft order(s) to confirm", "kpi-violet", "Orders", null);
            var others = new ArrayList<String>();
            String headline = null;
            for (var code : List.of("USD", "EUR", "GBP")) if (data.rates().containsKey(code)) {
                String text = Display.money(100, code).replace(".00", "") + " = " + Display.lira(Math.round(data.rates().get(code) / 10_000.0));
                if (headline == null) headline = text; else others.add(text);
            }
            var rates = card("Today's rates", headline == null ? "No rates" : headline, headline == null ? "Add rates in Master Data → Currencies" : String.join("   ·   ", others), "kpi-amber", "Master Data", null);
            var row = new HBox(16, revenue, margin, pipeline, rates);
            row.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
            box.getChildren().add(row);
            if (!month.topProducts().isEmpty()) {
                long best = month.topProducts().getFirst().revenueBaseMinor();
                var list = new VBox(10);
                for (var product : month.topProducts()) {
                    var bar = Charts.bar(best == 0 ? 0 : (double) product.revenueBaseMinor() / best, "meter-teal"); HBox.setHgrow(bar, Priority.ALWAYS);
                    var name = label(product.code() + " · " + product.name(), "muted"); name.setMinWidth(260); name.setMaxWidth(260);
                    var value = label(Display.lira(product.revenueBaseMinor()), "grid-total"); value.setMinWidth(130); value.setAlignment(Pos.CENTER_RIGHT);
                    var marginLabel = label(Display.margin(product.marginBp()) + " margin", "form-hint"); marginLabel.setMinWidth(100); marginLabel.setAlignment(Pos.CENTER_RIGHT);
                    var line = new HBox(12, name, bar, value, marginLabel); line.setAlignment(Pos.CENTER_LEFT); list.getChildren().add(line);
                }
                var top = new VBox(14, new VBox(3, label("Top styles this month", "section-title"), label("Confirmed sales in TRY and their margin", "muted")), list);
                top.getStyleClass().add("panel"); Motion.elevate(top);
                box.getChildren().add(top);
            }
        });
        return box;
    }

    private VBox card(String title, String value, String caption, String accent, String destination, Node extra) {
        var head = new HBox(10, label(title, "kpi-title")); head.setAlignment(Pos.CENTER_LEFT);
        var space = new Region(); HBox.setHgrow(space, Priority.ALWAYS); head.getChildren().add(space);
        if (extra != null) head.getChildren().add(extra);
        var card = new VBox(12, head, label(value, "kpi-value"), label(caption, "kpi-caption"));
        card.getStyleClass().addAll("kpi", accent); card.setMaxWidth(Double.MAX_VALUE); card.setMinWidth(0);
        card.setOnMouseClicked(e -> app.navigate(destination));
        return Motion.hoverLift(Motion.elevate(card));
    }

    private static VBox money(String title, long minor) { return tile(title, Display.lira(minor)); }
    private static VBox percent(String title, Integer bp) { return tile(title, Display.margin(bp)); }
    private static VBox tile(String title, String value) {
        var box = new VBox(10, label(title, "muted"), label(value, "metric-value")); box.getStyleClass().add("metric"); box.setMaxWidth(Double.MAX_VALUE); return box;
    }

    // ------------------------------------------------------------------ master data: currencies

    private record CurrencyData(List<Currency> currencies, List<ExchangeRate> rates, Map<String, Long> today) { }

    Node currenciesTab(Runnable refresh) {
        var box = new VBox(14, label("Loading currencies...", "muted"));
        app.run(() -> new CurrencyData(app.backend().currencies().currencies(app.session()), app.backend().currencies().rates(app.session(), null, 200),
                app.backend().currencies().todaysRates(app.session())), data -> {
            var currencies = table(data.currencies(), col("Code", Currency::code), col("Currency", Currency::name), col("Symbol", Currency::symbol),
                    col("Today (TRY per unit)", c -> c.code().equals(Money.BASE) ? "Base currency" : data.today().containsKey(c.code()) ? Display.rate(data.today().get(c.code())) : "No rate"));
            var rates = table(data.rates(), col("Date", r -> r.date().toString()), col("Currency", ExchangeRate::currency), col("TRY per unit", r -> Display.rate(r.rateMicros())));
            var addRate = button("+ Exchange rate", "primary", () -> rateForm(data.currencies(), refresh));
            var addCurrency = button("+ Currency", "secondary", () -> new EntryForm(app.window(), "New currency").text("code", "Code (3 letters)", "")
                    .text("name", "Name", "").text("symbol", "Symbol", "").show().ifPresent(v -> {
                        String code = v.text("code"), name = v.text("name"), symbol = v.text("symbol");
                        app.run(() -> app.backend().currencies().createCurrency(app.session(), code, name, symbol), ignored -> refresh.run());
                    }));
            permitted(addRate, Permission.MANAGE_COSTING); permitted(addCurrency, Permission.MANAGE_COSTING);
            box.getChildren().setAll(new HBox(10, addRate, addCurrency), currencies, panel("Rate history", rates,
                    note("Rates are entered by hand as TRY per one unit. Conversions use the latest rate on or before the day; purchase orders lock the rate when placed and customer orders when confirmed.")));
        });
        return box;
    }

    private void rateForm(List<Currency> currencies, Runnable refresh) {
        var foreign = currencies.stream().filter(c -> !c.code().equals(Money.BASE)).toList();
        new EntryForm(app.window(), "Exchange rate").pick("currency", "Currency", foreign, c -> c.code() + " · " + c.name())
                .date("date", "Date", LocalDate.now()).text("rate", "TRY per unit (e.g. 42.4750)", "").show().ifPresent(v -> {
                    try {
                        String code = v.choice("currency", Currency.class).code(); var date = v.date("date"); long micros = Display.micros(v.text("rate"));
                        app.run(() -> app.backend().currencies().setRate(app.session(), code, date, micros), ignored -> refresh.run());
                    } catch (IllegalArgumentException invalid) { app.showNotice(invalid.getMessage()); }
                });
    }

    // ------------------------------------------------------------------ materials: colour, colourways, cost

    void materialColour(Material material, List<Color> palette, Long current, Runnable refresh) {
        var none = new Color(0, "NONE", "No colour", null, null);
        var options = new ArrayList<Color>(); options.add(none); options.addAll(palette);
        var form = new EntryForm(app.window(), "Colour - " + material.code()).pick("colour", "Palette colour", options, c -> c.id() == 0 ? c.name() : c.code() + " · " + c.name());
        form.show().ifPresent(v -> {
            var chosen = v.choice("colour", Color.class); Long colourId = chosen.id() == 0 ? null : chosen.id();
            app.run(() -> { app.backend().materials().setColor(app.session(), material.id(), colourId); return true; }, ignored -> refresh.run());
        });
    }

    void colourways(Material material, List<Color> palette, Runnable refresh) {
        if (palette.isEmpty()) { app.showNotice("Add palette colours first."); return; }
        var form = new EntryForm(app.window(), "Colourways - " + material.code())
                .note("Creates one material per colour (" + material.code() + "-COLOUR) with the same unit and textile card.");
        for (var colour : palette) form.check("c-" + colour.id(), colour.code() + " · " + colour.name(), false);
        form.show().ifPresent(v -> {
            var chosen = palette.stream().filter(c -> v.checked("c-" + c.id())).map(Color::id).toList();
            if (chosen.isEmpty()) { app.showNotice("Select at least one colour."); return; }
            app.run(() -> app.backend().materials().generateColorways(app.session(), material.id(), chosen),
                    created -> { app.showNotice(created.size() + " colourway material(s) created."); refresh.run(); });
        });
    }

    void materialCost(Material material, MaterialCost current, Runnable refresh) {
        new EntryForm(app.window(), "Material cost - " + material.code())
                .note("TRY per " + Display.unit(material.unit()).toLowerCase(Locale.ROOT).replaceAll("s$", "") + ". A later goods receipt with a price replaces this value.")
                .text("cost", "Unit cost (TRY)", current == null ? "" : Display.amountText(current.unitCostMinor())).show().ifPresent(v -> {
                    try {
                        Long cost = Display.minor(v.text("cost"));
                        if (cost == null) throw new IllegalArgumentException("Enter a cost.");
                        app.run(() -> app.backend().pricing().setMaterialCost(app.session(), material.id(), cost), ignored -> refresh.run());
                    } catch (IllegalArgumentException invalid) { app.showNotice(invalid.getMessage()); }
                });
    }

    static String costText(MaterialCost cost) {
        if (cost == null) return "—";
        return Display.lira(cost.unitCostMinor()) + (cost.source() == CostSource.PURCHASE ? " (PO)" : "");
    }

    // ------------------------------------------------------------------ warehouses: customer ownership

    void warehouseOwner(Warehouse warehouse, List<Customer> customers, Runnable refresh) {
        var company = new Customer(0, "COMPANY", "Company stock (no owner)", null, null);
        var options = new ArrayList<Customer>(); options.add(company); options.addAll(customers);
        new EntryForm(app.window(), "Owner - " + warehouse.code())
                .note("A customer-owned warehouse holds fabric the customer supplied. Its stock is cut only for that customer's orders, cannot be bought into "
                        + "or moved to other owners, and is not costed in that customer's orders. Ownership can change only while the warehouse is empty.")
                .pick("owner", "Owner", options, Customer::name).show().ifPresent(v -> {
                    var chosen = v.choice("owner", Customer.class); Long owner = chosen.id() == 0 ? null : chosen.id();
                    app.run(() -> { app.backend().warehouses().setOwner(app.session(), warehouse.id(), owner); return true; }, ignored -> refresh.run());
                });
    }

    // ------------------------------------------------------------------ helpers

    private void permitted(Node node, Permission permission) { node.setVisible(app.can(permission)); node.setManaged(node.isVisible()); }

    private static Label hint(String text) { var hint = label(text, "form-hint"); hint.setWrapText(true); return hint; }
}
