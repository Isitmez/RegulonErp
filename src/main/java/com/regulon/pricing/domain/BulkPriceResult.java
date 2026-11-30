package com.regulon.pricing.domain;

import java.util.List;
import java.util.Map;

/** Products whose price list changed, and products left unchanged with the reason. */
public record BulkPriceResult(List<Long> updated, Map<Long, String> skipped) {
    public BulkPriceResult { updated = List.copyOf(updated); skipped = Map.copyOf(skipped); }
}
