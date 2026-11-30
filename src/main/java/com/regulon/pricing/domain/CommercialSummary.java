package com.regulon.pricing.domain;

import java.time.LocalDate;
import java.util.List;

/**
 * Commercial figures for orders created in a period, in the base currency. Revenue counts every priced line with a
 * known rate; cost and margin count lines that also have a complete cost. Drafts are reported as pipeline only.
 */
public record CommercialSummary(LocalDate from, LocalDate to, int confirmedOrders, long revenueBaseMinor, long costedRevenueBaseMinor,
                                long costBaseMinor, Integer marginBp, int draftOrders, long draftValueBaseMinor, List<ProductSales> topProducts) {
    public CommercialSummary { topProducts = List.copyOf(topProducts); }

    /** Confirmed sales of one product in the period. */
    public record ProductSales(long productId, String code, String name, long quantity, long revenueBaseMinor, Integer marginBp) { }
}
