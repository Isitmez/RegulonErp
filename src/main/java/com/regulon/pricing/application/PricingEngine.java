package com.regulon.pricing.application;

import com.regulon.common.domain.ErrorCode;
import com.regulon.common.domain.RegulonException;
import com.regulon.costing.domain.MinorMoney;
import com.regulon.pricing.domain.*;
import com.regulon.pricing.persistence.PricingRepository;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Trusted internal coordinator for rates, costs and order pricing. Callers authorize and own the surrounding
 * transaction, as with {@code StockPosting}.
 */
public final class PricingEngine {
    private final PricingRepository repository;
    private final Clock clock;

    public PricingEngine(PricingRepository repository, Clock clock) {
        this.repository = Objects.requireNonNull(repository);
        this.clock = Objects.requireNonNull(clock);
    }

    public LocalDate today() { return LocalDate.now(clock); }

    // ------------------------------------------------------------------ rates

    /** TRY per unit in micros on or before {@code date}; TRY itself is always 1. */
    public Optional<Long> rate(Connection c, String currency, LocalDate date) throws SQLException {
        if (Money.BASE.equals(currency)) return Optional.of(Money.RATE_SCALE);
        return repository.latestRate(c, currency, date).map(ExchangeRate::rateMicros);
    }

    public long requireRate(Connection c, String currency, LocalDate date) throws SQLException {
        return rate(c, currency, date).orElseThrow(() -> new RegulonException(ErrorCode.BUSINESS_RULE,
                "No " + currency + " exchange rate on or before " + date + ". Enter the rate under Master Data → Currencies."));
    }

    // ------------------------------------------------------------------ costs

    /** Unit cost of a variant from its latest BOM. Materials in {@code customerSupplied} cost nothing. */
    public VariantCost variantCost(Connection c, PricingRepository.VariantRow variant, ProductPricing pricing,
                                   Map<Long, MaterialCost> costs, Set<Long> customerSupplied) throws SQLException {
        var sam = repository.routingSam(c, variant.productId());
        long labour = sam.isPresent() ? repository.costSettings(c).labourMinor(sam.get()) : pricing == null ? 0 : pricing.labourCostMinor();
        int overheadBp = pricing == null ? 0 : pricing.overheadBp();
        var bom = repository.latestBom(c, variant.id());
        long materials = 0;
        var missing = new ArrayList<Long>();
        if (bom.isPresent()) for (var component : repository.bomComponents(c, bom.get()).entrySet()) {
            if (customerSupplied.contains(component.getKey())) continue;
            var cost = costs.get(component.getKey());
            if (cost == null) { missing.add(component.getKey()); continue; }
            materials = Money.add(materials, MinorMoney.materialCost(component.getValue(), cost.unitCostMinor()));
        }
        long overhead = Money.share(Money.add(materials, labour), overheadBp, RoundingMode.HALF_UP);
        long total = Money.add(Money.add(materials, labour), overhead);
        return new VariantCost(variant.id(), variant.sku(), variant.size(), variant.color(), bom.orElse(null),
                materials, labour, overhead, total, missing);
    }

    public List<VariantCost> productCosts(Connection c, long productId, ProductPricing pricing) throws SQLException {
        var costs = repository.materialCosts(c);
        var result = new ArrayList<VariantCost>();
        for (var variant : repository.variants(c, productId)) result.add(variantCost(c, variant, pricing, costs, Set.of()));
        return result;
    }

    public PricingSheet sheet(Connection c, long productId) throws SQLException {
        var pricing = repository.pricing(c, productId).orElse(null);
        var variants = productCosts(c, productId, pricing);
        var complete = variants.stream().filter(VariantCost::complete).toList();
        Long maxCost = complete.isEmpty() ? null : complete.stream().mapToLong(VariantCost::totalMinor).max().orElseThrow();
        Long rate = pricing == null ? null : rate(c, pricing.currency(), today()).orElse(null);
        Long suggested = null;
        if (pricing != null && pricing.targetMarginBp() != null && rate != null && maxCost != null && complete.size() == variants.size())
            suggested = Money.fromBase(Money.priceForMargin(maxCost, pricing.targetMarginBp()), rate, RoundingMode.CEILING);
        var tiers = new ArrayList<TierMargin>();
        if (pricing != null) for (var tier : pricing.tiers()) {
            Long base = rate == null ? null : Money.toBase(tier.unitPriceMinor(), rate);
            Integer low = null, high = null;
            if (base != null) for (var cost : complete) {
                Integer margin = Money.marginBp(base, cost.totalMinor());
                if (margin == null) continue;
                low = low == null ? margin : Math.min(low, margin);
                high = high == null ? margin : Math.max(high, margin);
            }
            tiers.add(new TierMargin(tier.minQuantity(), tier.unitPriceMinor(), base, low, high));
        }
        var sam = repository.routingSam(c, productId);
        Long routingLabour = sam.isPresent() ? repository.costSettings(c).labourMinor(sam.get()) : null;
        return new PricingSheet(productId, pricing, rate, variants, maxCost, suggested, tiers, sam.orElse(null), routingLabour);
    }

    // ------------------------------------------------------------------ orders

    /** Re-prices every line of a draft order: the tier comes from the product's total quantity in the order. */
    public void repriceOrder(Connection c, long orderId) throws SQLException {
        repository.clearOrderPrices(c, orderId);
        var lines = repository.orderLines(c, orderId);
        var totals = new HashMap<Long, Long>();
        for (var line : lines) totals.merge(line.productId(), line.quantity(), Long::sum);
        var pricings = new HashMap<Long, Optional<ProductPricing>>();
        for (var line : lines) {
            if (!pricings.containsKey(line.productId())) pricings.put(line.productId(), repository.pricing(c, line.productId()));
            var pricing = pricings.get(line.productId());
            if (pricing.isEmpty()) continue;
            var tier = pricing.get().tierFor(totals.get(line.productId()));
            repository.insertLinePrice(c, line.lineId(), pricing.get().currency(), tier.unitPriceMinor());
        }
    }

    public void forgetLine(Connection c, long lineId) throws SQLException { repository.forgetLine(c, lineId); }

    /** Freezes the exchange rate and the unit cost of every priced line when the order is confirmed. */
    public void lockOrder(Connection c, long orderId) throws SQLException {
        var order = repository.order(c, orderId).orElseThrow();
        var prices = repository.linePrices(c, orderId);
        if (prices.isEmpty()) return;
        var supplied = new HashSet<>(repository.customerSuppliedMaterials(c, order.customerId()));
        var costs = repository.materialCosts(c);
        var date = today();
        for (var line : repository.orderLines(c, orderId)) {
            var price = prices.get(line.lineId());
            if (price == null) continue;
            long rate = requireRate(c, price.currency(), date);
            var pricing = repository.pricing(c, line.productId()).orElse(null);
            var variant = repository.variant(c, line.variantId()).orElseThrow();
            var cost = variantCost(c, variant, pricing, costs, supplied);
            repository.lockLinePrice(c, line.lineId(), rate, cost.complete() ? cost.totalMinor() : null);
        }
    }

    public OrderProfit orderProfit(Connection c, long orderId) throws SQLException {
        var order = repository.order(c, orderId).orElseThrow(() -> new RegulonException(ErrorCode.NOT_FOUND, "Order was not found"));
        boolean locked = !order.status().equals("DRAFT");
        var prices = repository.linePrices(c, orderId);
        var supplied = new HashSet<>(repository.customerSuppliedMaterials(c, order.customerId()));
        var costs = repository.materialCosts(c);
        var date = today();
        var rates = new HashMap<String, Optional<Long>>();
        var lines = new ArrayList<OrderProfitLine>();
        long revenue = 0, cost = 0;
        boolean complete = true;
        for (var line : repository.orderLines(c, orderId)) {
            var price = prices.get(line.lineId());
            Long unitPrice = null, lineTotal = null, revenueBase = null, unitCost = null, costBase = null;
            String currency = null;
            if (price != null) {
                currency = price.currency();
                unitPrice = price.unitPriceMinor();
                lineTotal = Money.times(unitPrice, line.quantity());
                Long rate = price.rateMicros();
                if (rate == null) {
                    if (!rates.containsKey(currency)) rates.put(currency, rate(c, currency, date));
                    rate = rates.get(currency).orElse(null);
                }
                if (rate != null) revenueBase = Money.toBase(lineTotal, rate);
            }
            if (locked && price != null) unitCost = price.unitCostMinor();
            else {
                var pricing = repository.pricing(c, line.productId()).orElse(null);
                var variant = repository.variant(c, line.variantId()).orElseThrow();
                var computed = variantCost(c, variant, pricing, costs, supplied);
                if (computed.complete()) unitCost = computed.totalMinor();
            }
            if (unitCost != null) costBase = Money.times(unitCost, line.quantity());
            Integer margin = revenueBase != null && costBase != null ? Money.marginBp(revenueBase, costBase) : null;
            var profitLine = new OrderProfitLine(line.lineId(), line.variantId(), line.sku(), line.quantity(), currency, unitPrice,
                    lineTotal, revenueBase, unitCost, costBase, margin);
            lines.add(profitLine);
            if (profitLine.complete()) { revenue = Money.add(revenue, revenueBase); cost = Money.add(cost, costBase); }
            else complete = false;
        }
        return new OrderProfit(orderId, locked, lines, revenue, cost, Money.marginBp(revenue, cost), complete && !lines.isEmpty());
    }

    // ------------------------------------------------------------------ purchasing

    /** Called on goods receipt: the material's cost becomes the line price converted at the order's locked rate. */
    public void recordPurchaseCost(Connection c, long materialId, long unitPriceMinor, long rateMicros, String reference) throws SQLException {
        repository.saveMaterialCost(c, materialId, Money.toBase(unitPriceMinor, rateMicros), CostSource.PURCHASE, reference);
    }
}
