package com.regulon.pricing.domain;

import java.util.Map;

/**
 * Purchase order value. {@code rateMicros} is the locked rate after placing, otherwise today's rate if known.
 * {@code totalBaseMinor} is null when no rate is known. Unpriced lines are absent from {@code unitPrices}.
 */
public record PurchaseValuation(long orderId, String currency, Long rateMicros, boolean rateLocked, Map<Long, Long> unitPrices,
                                long totalMinor, Long totalBaseMinor, boolean fullyPriced) {
    public PurchaseValuation { unitPrices = Map.copyOf(unitPrices); }
}
