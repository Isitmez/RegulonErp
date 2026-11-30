package com.regulon.pricing.domain;

/** One order line with price (price list currency) and cost (base currency); null fields are unknown. */
public record OrderProfitLine(long lineId, long variantId, String sku, long quantity, String currency, Long unitPriceMinor,
                              Long lineTotalMinor, Long revenueBaseMinor, Long unitCostMinor, Long costBaseMinor, Integer marginBp) {
    public boolean complete() { return revenueBaseMinor != null && costBaseMinor != null; }
}
