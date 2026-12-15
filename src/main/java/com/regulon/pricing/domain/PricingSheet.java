package com.regulon.pricing.domain;

import java.util.List;

/**
 * Everything the pricing view needs for one product. {@code pricing} is null when no price list exists yet,
 * {@code rateMicros} is null when today's rate for the price list currency is missing.
 * {@code suggestedPriceMinor} is the quantity-1 price (price list currency) that meets the target margin on the
 * most expensive variant; null when the target, the rate or a complete cost is missing.
 * {@code routingSamMilli} and {@code routingLabourMinor} are set when labour comes from the product's sewing operations.
 */
public record PricingSheet(long productId, ProductPricing pricing, Long rateMicros, List<VariantCost> variants,
                           Long maxCostMinor, Long suggestedPriceMinor, List<TierMargin> tiers, Long routingSamMilli, Long routingLabourMinor) {
    public PricingSheet { variants = List.copyOf(variants); tiers = List.copyOf(tiers); }
}
