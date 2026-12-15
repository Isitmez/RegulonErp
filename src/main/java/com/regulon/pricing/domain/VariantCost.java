package com.regulon.pricing.domain;

import java.util.List;

/**
 * Unit cost of a variant in the base currency: latest BOM materials + labour + overhead. Incomplete when the variant
 * has no BOM or some materials have no cost.
 */
public record VariantCost(long variantId, String sku, String size, String color, Long bomVersionId,
                          long materialMinor, long labourMinor, long overheadMinor, long totalMinor,
                          List<Long> missingMaterialIds) {
    public VariantCost { missingMaterialIds = List.copyOf(missingMaterialIds); }

    public boolean complete() { return bomVersionId != null && missingMaterialIds.isEmpty(); }
}
