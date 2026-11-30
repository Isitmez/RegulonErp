package com.regulon.pricing.domain;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import static com.regulon.masterdata.domain.MasterDataValidation.*;

/**
 * Price list of a product: quantity tiers in one currency, plus labour per piece (base currency) and an overhead
 * share applied to materials and labour. Tiers are sorted and must start at quantity 1.
 */
public record ProductPricing(long productId, String currency, long labourCostMinor, int overheadBp, Integer targetMarginBp,
                             List<PriceTier> tiers) {
    public ProductPricing {
        id(productId);
        currency = Currency.code(currency);
        Money.amount(labourCostMinor, "Labour cost");
        if (overheadBp < 0 || overheadBp > 10_000) invalid("Overhead must be 0% to 100%");
        if (targetMarginBp != null && (targetMarginBp < 0 || targetMarginBp > 9_500)) invalid("Target margin must be 0% to 95%");
        if (tiers == null || tiers.isEmpty() || tiers.size() > 20) invalid("A price list needs 1 to 20 tiers");
        var seen = new HashSet<Long>();
        for (var tier : tiers) {
            if (tier == null) invalid("Price tiers cannot be empty");
            if (!seen.add(tier.minQuantity())) invalid("Each tier quantity can occur once");
        }
        if (!seen.contains(1L)) invalid("The price list needs a tier starting at quantity 1");
        tiers = tiers.stream().sorted(Comparator.comparingLong(PriceTier::minQuantity)).toList();
    }

    /** The tier for an order quantity: the highest minimum quantity not above it. */
    public PriceTier tierFor(long quantity) {
        PriceTier chosen = tiers.getFirst();
        for (var tier : tiers) if (tier.minQuantity() <= quantity) chosen = tier;
        return chosen;
    }

    public long basePrice() { return tiers.getFirst().unitPriceMinor(); }

    public ProductPricing withTiers(List<PriceTier> replacement, Integer targetMargin) {
        return new ProductPricing(productId, currency, labourCostMinor, overheadBp, targetMargin, replacement);
    }
}
