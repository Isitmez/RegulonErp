package com.regulon.pricing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.common.infrastructure.database.TransactionManager;
import com.regulon.pricing.domain.*;
import com.regulon.pricing.persistence.PricingRepository;
import com.regulon.security.application.Authorization;
import com.regulon.security.domain.Permission;
import com.regulon.security.domain.Session;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import static com.regulon.activity.persistence.ActivityRepository.record;
import static com.regulon.masterdata.domain.MasterDataValidation.id;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;
import static com.regulon.masterdata.persistence.JdbcMasterDataSupport.missing;

/** Material costs, product price lists with quantity tiers, margins, bulk repricing and order profitability. */
public final class PricingService implements PricingServiceApi {
    private final TransactionManager transactions;
    private final Authorization authorization;
    private final PricingRepository repository;
    private final PricingEngine engine;

    public PricingService(TransactionManager transactions, Authorization authorization, PricingRepository repository, PricingEngine engine) {
        this.transactions = Objects.requireNonNull(transactions);
        this.authorization = Objects.requireNonNull(authorization);
        this.repository = Objects.requireNonNull(repository);
        this.engine = Objects.requireNonNull(engine);
    }

    // ------------------------------------------------------------------ material costs

    /** Sets a material's TRY cost per base unit by hand. A later goods receipt overwrites it. */
    public MaterialCost setMaterialCost(Session session, long materialId, long unitCostMinor) {
        id(materialId); Money.amount(unitCostMinor, "Material cost");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            if (!repository.materialExists(c, materialId)) throw missing("Material");
            repository.saveMaterialCost(c, materialId, unitCostMinor, CostSource.MANUAL, null);
            record(c, actor, "Pricing", "MATERIAL_COST_SET", "Material #" + materialId, unitCostMinor + " kuruş per unit");
            return repository.materialCost(c, materialId).orElseThrow();
        });
    }

    public Map<Long, MaterialCost> materialCosts(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return Map.copyOf(repository.materialCosts(c));
        });
    }

    // ------------------------------------------------------------------ price lists

    public ProductPricing savePricing(Session session, ProductPricing pricing) {
        Objects.requireNonNull(pricing, "pricing");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            if (!repository.productExists(c, pricing.productId())) throw missing("Product");
            if (!repository.currencyExists(c, pricing.currency())) throw missing("Currency");
            repository.savePricing(c, pricing);
            record(c, actor, "Pricing", "PRICE_LIST_SAVED", "Product #" + pricing.productId(),
                    pricing.tiers().size() + " tier(s) in " + pricing.currency());
            return repository.pricing(c, pricing.productId()).orElseThrow();
        });
    }

    public Optional<ProductPricing> pricing(Session session, long productId) {
        id(productId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return repository.pricing(c, productId);
        });
    }

    public Map<Long, ProductPricing> pricings(Session session) {
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return Map.copyOf(repository.pricings(c));
        });
    }

    /** Costs, tier margins and the target-margin price for one product. */
    public PricingSheet sheet(Session session, long productId) {
        id(productId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            if (!repository.productExists(c, productId)) throw missing("Product");
            return engine.sheet(c, productId);
        });
    }

    /** Applies one rule to many price lists in a single transaction; products that cannot be repriced are reported. */
    public BulkPriceResult bulkReprice(Session session, List<Long> productIds, BulkPriceRule rule) {
        Objects.requireNonNull(rule, "rule");
        if (productIds == null || productIds.isEmpty() || productIds.size() > 500) invalid("Select 1 to 500 products");
        var ids = new ArrayList<Long>();
        for (var productId : new HashSet<>(productIds)) ids.add(id(productId));
        ids.sort(null);
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            var updated = new ArrayList<Long>();
            var skipped = new LinkedHashMap<Long, String>();
            for (long productId : ids) {
                if (!repository.productExists(c, productId)) throw missing("Product");
                var pricing = repository.pricing(c, productId).orElse(null);
                if (pricing == null) { skipped.put(productId, "No price list"); continue; }
                var replacement = switch (rule) {
                    case BulkPriceRule.PercentChange change -> pricing.withTiers(pricing.tiers().stream()
                            .map(t -> new PriceTier(t.minQuantity(), Money.share(t.unitPriceMinor(), 10_000L + change.changeBp(), RoundingMode.HALF_UP)))
                            .toList(), pricing.targetMarginBp());
                    case BulkPriceRule.TargetMargin target -> targetPrice(c, pricing, target.marginBp(), skipped);
                };
                if (replacement == null) continue;
                repository.savePricing(c, replacement);
                updated.add(productId);
            }
            record(c, actor, "Pricing", "BULK_REPRICED", updated.size() + " product(s)", describe(rule) + "; skipped " + skipped.size());
            return new BulkPriceResult(updated, skipped);
        });
    }

    private ProductPricing targetPrice(Connection c, ProductPricing pricing, int marginBp, Map<Long, String> skipped) throws SQLException {
        var costs = engine.productCosts(c, pricing.productId(), pricing);
        if (costs.isEmpty()) { skipped.put(pricing.productId(), "No variants"); return null; }
        var incomplete = costs.stream().filter(v -> !v.complete()).map(VariantCost::sku).toList();
        if (!incomplete.isEmpty()) { skipped.put(pricing.productId(), "Missing BOM or material cost: " + String.join(", ", incomplete)); return null; }
        var rate = engine.rate(c, pricing.currency(), engine.today());
        if (rate.isEmpty()) { skipped.put(pricing.productId(), "No " + pricing.currency() + " exchange rate"); return null; }
        long maxCost = costs.stream().mapToLong(VariantCost::totalMinor).max().orElseThrow();
        long newBase = Money.fromBase(Money.priceForMargin(maxCost, marginBp), rate.get(), RoundingMode.CEILING);
        long oldBase = pricing.basePrice();
        var tiers = pricing.tiers().stream().map(t -> new PriceTier(t.minQuantity(), oldBase == 0 || t.minQuantity() == 1 ? newBase
                : Money.share(newBase, scaledRatio(t.unitPriceMinor(), oldBase), RoundingMode.HALF_UP))).toList();
        return pricing.withTiers(tiers, marginBp);
    }

    /** Ratio of a tier to the base tier in basis points. */
    private static long scaledRatio(long tierPrice, long basePrice) {
        return BigDecimal.valueOf(tierPrice).multiply(BigDecimal.valueOf(10_000))
                .divide(BigDecimal.valueOf(basePrice), 0, RoundingMode.HALF_UP).longValueExact();
    }

    private static String describe(BulkPriceRule rule) {
        return switch (rule) {
            case BulkPriceRule.PercentChange change -> "change " + change.changeBp() + " bp";
            case BulkPriceRule.TargetMargin target -> "target margin " + target.marginBp() + " bp";
        };
    }

    // ------------------------------------------------------------------ labour settings

    public CostSettings costSettings(Session session) {
        return transactions.inTransaction(c -> { authorization.require(c, session, Permission.READ_OPERATIONS); return repository.costSettings(c); });
    }

    /** Minute cost and efficiency used for products whose labour comes from sewing operations. */
    public CostSettings saveCostSettings(Session session, CostSettings settings) {
        Objects.requireNonNull(settings, "settings");
        return transactions.inTransaction(c -> {
            long actor = authorization.require(c, session, Permission.MANAGE_COSTING);
            repository.saveCostSettings(c, settings);
            record(c, actor, "Pricing", "LABOUR_SETTINGS_SAVED", "Costing settings", settings.minuteCostMinor() + " kuruş/min at " + settings.efficiencyBp() + " bp");
            return repository.costSettings(c);
        });
    }

    // ------------------------------------------------------------------ commercial summary

    /** Revenue, margin, draft pipeline and top products for orders created between {@code from} and {@code to}. */
    public CommercialSummary commercialSummary(Session session, java.time.LocalDate from, java.time.LocalDate to) {
        if (from == null || to == null || to.isBefore(from)) invalid("Choose a valid period");
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            int confirmed = 0, drafts = 0;
            long revenue = 0, costedRevenue = 0, cost = 0, pipeline = 0;
            record Sales(long quantity, long revenue, long costedRevenue, long cost) { }
            var products = new LinkedHashMap<Long, Sales>();
            for (var order : repository.ordersCreated(c, from, to)) {
                var profit = engine.orderProfit(c, order.id());
                boolean draft = order.status().equals("DRAFT");
                if (draft) drafts++; else confirmed++;
                for (var line : profit.lines()) {
                    if (line.revenueBaseMinor() == null) continue;
                    if (draft) { pipeline = Money.add(pipeline, line.revenueBaseMinor()); continue; }
                    revenue = Money.add(revenue, line.revenueBaseMinor());
                    long lineCostedRevenue = line.costBaseMinor() == null ? 0 : line.revenueBaseMinor();
                    long lineCost = line.costBaseMinor() == null ? 0 : line.costBaseMinor();
                    costedRevenue = Money.add(costedRevenue, lineCostedRevenue); cost = Money.add(cost, lineCost);
                    long product = repository.variant(c, line.variantId()).orElseThrow().productId();
                    var previous = products.getOrDefault(product, new Sales(0, 0, 0, 0));
                    products.put(product, new Sales(previous.quantity() + line.quantity(), Money.add(previous.revenue(), line.revenueBaseMinor()),
                            Money.add(previous.costedRevenue(), lineCostedRevenue), Money.add(previous.cost(), lineCost)));
                }
            }
            var top = new ArrayList<CommercialSummary.ProductSales>();
            for (var entry : products.entrySet()) {
                var name = repository.product(c, entry.getKey()).orElseThrow();
                var sales = entry.getValue();
                top.add(new CommercialSummary.ProductSales(entry.getKey(), name.code(), name.name(), sales.quantity(), sales.revenue(),
                        Money.marginBp(sales.costedRevenue(), sales.cost())));
            }
            top.sort(java.util.Comparator.comparingLong(CommercialSummary.ProductSales::revenueBaseMinor).reversed());
            return new CommercialSummary(from, to, confirmed, revenue, costedRevenue, cost, Money.marginBp(costedRevenue, cost), drafts, pipeline,
                    top.subList(0, Math.min(5, top.size())));
        });
    }

    /**
     * Sales of a period: orders created in it (not cancelled) at their line prices in TRY, per chart bucket, customer and
     * product; drafts are counted as the pipeline only. Margins use the lines that have a cost.
     */
    public com.regulon.reporting.domain.SalesReport salesReport(Session session, java.time.LocalDate from, java.time.LocalDate to) {
        if (from == null || to == null || to.isBefore(from) || to.toEpochDay() - from.toEpochDay() > 3660) invalid("Choose a valid period of up to ten years");
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var buckets = com.regulon.reporting.domain.ReportPeriods.buckets(from, to);
            long[][] points = new long[buckets.size()][3];
            record Sum(long orders, long pieces, long revenue, long costedRevenue, long cost) {
                Sum plus(long o, long p, long r, long cr, long c) { return new Sum(orders + o, pieces + p, Money.add(revenue, r), Money.add(costedRevenue, cr), Money.add(cost, c)); }
            }
            var customers = new LinkedHashMap<Long, Sum>(); var customerNames = new java.util.HashMap<Long, String>();
            var products = new LinkedHashMap<Long, Sum>();
            Sum total = new Sum(0, 0, 0, 0, 0); int drafts = 0; long pipeline = 0;
            for (var order : repository.periodOrders(c, from, to)) {
                var profit = engine.orderProfit(c, order.id());
                if (order.status().equals("DRAFT")) {
                    drafts++;
                    for (var line : profit.lines()) if (line.revenueBaseMinor() != null) pipeline = Money.add(pipeline, line.revenueBaseMinor());
                    continue;
                }
                long pieces = 0, revenue = 0, costedRevenue = 0, cost = 0;
                for (var line : profit.lines()) {
                    pieces += line.quantity();
                    if (line.revenueBaseMinor() == null) continue;
                    revenue = Money.add(revenue, line.revenueBaseMinor());
                    long lineCostedRevenue = line.costBaseMinor() == null ? 0 : line.revenueBaseMinor(), lineCost = line.costBaseMinor() == null ? 0 : line.costBaseMinor();
                    costedRevenue = Money.add(costedRevenue, lineCostedRevenue); cost = Money.add(cost, lineCost);
                    long product = repository.variant(c, line.variantId()).orElseThrow().productId();
                    products.merge(product, new Sum(0, line.quantity(), line.revenueBaseMinor(), lineCostedRevenue, lineCost),
                            (a, b) -> a.plus(0, b.pieces(), b.revenue(), b.costedRevenue(), b.cost()));
                }
                total = total.plus(1, pieces, revenue, costedRevenue, cost);
                customerNames.put(order.customerId(), order.customer());
                customers.merge(order.customerId(), new Sum(1, pieces, revenue, costedRevenue, cost), (a, b) -> a.plus(1, b.pieces(), b.revenue(), b.costedRevenue(), b.cost()));
                int index = com.regulon.reporting.domain.ReportPeriods.index(buckets, order.created());
                if (index >= 0) { points[index][0] = Money.add(points[index][0], revenue); points[index][1]++; points[index][2] += pieces; }
            }
            var trend = new ArrayList<com.regulon.reporting.domain.SalesReport.Point>();
            for (int i = 0; i < buckets.size(); i++) {
                var b = buckets.get(i);
                trend.add(new com.regulon.reporting.domain.SalesReport.Point(b.label(), b.start(), b.end(), points[i][0], (int) points[i][1], points[i][2]));
            }
            var customerList = new ArrayList<com.regulon.reporting.domain.SalesReport.Customer>();
            customers.forEach((id, s) -> customerList.add(new com.regulon.reporting.domain.SalesReport.Customer(id, customerNames.get(id), (int) s.orders(), s.pieces(), s.revenue(),
                    Money.marginBp(s.costedRevenue(), s.cost()))));
            customerList.sort(java.util.Comparator.comparingLong(com.regulon.reporting.domain.SalesReport.Customer::revenueMinor).reversed());
            var productList = new ArrayList<com.regulon.reporting.domain.SalesReport.Product>();
            for (var entry : products.entrySet()) {
                var name = repository.product(c, entry.getKey()).orElseThrow(); var s = entry.getValue();
                productList.add(new com.regulon.reporting.domain.SalesReport.Product(entry.getKey(), name.code(), name.name(), s.pieces(), s.revenue(), Money.marginBp(s.costedRevenue(), s.cost())));
            }
            productList.sort(java.util.Comparator.comparingLong(com.regulon.reporting.domain.SalesReport.Product::revenueMinor).reversed());
            return new com.regulon.reporting.domain.SalesReport(from, to, (int) total.orders(), total.pieces(), total.revenue(), total.costedRevenue(), total.cost(),
                    Money.marginBp(total.costedRevenue(), total.cost()), drafts, pipeline, trend, customerList, productList);
        });
    }

    // ------------------------------------------------------------------ orders and production

    public OrderProfit orderProfit(Session session, long orderId) {
        id(orderId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            return engine.orderProfit(c, orderId);
        });
    }

    /**
     * Suggested TRY unit costs for a production's materials, for the costing screen. Materials the order's customer
     * supplied cost zero; materials without a cost are absent.
     */
    public Map<Long, Long> suggestedUnitCosts(Session session, long productionId) {
        id(productionId);
        return transactions.inTransaction(c -> {
            authorization.require(c, session, Permission.READ_OPERATIONS);
            var customer = repository.productionCustomer(c, productionId)
                    .orElseThrow(() -> new RegulonException(ErrorCode.NOT_FOUND, "Production order was not found"));
            var supplied = new HashSet<>(repository.customerSuppliedMaterials(c, customer));
            var costs = repository.materialCosts(c);
            var result = new LinkedHashMap<Long, Long>();
            for (long material : repository.productionMaterials(c, productionId).keySet()) {
                if (supplied.contains(material)) result.put(material, 0L);
                else if (costs.containsKey(material)) result.put(material, costs.get(material).unitCostMinor());
            }
            return Map.copyOf(result);
        });
    }
}
