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
public final class PricingService {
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
