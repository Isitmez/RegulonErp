package com.regulon.pricing.domain;

/** A tier with its base-currency price and the lowest and highest margin across the costed variants. */
public record TierMargin(long minQuantity, long unitPriceMinor, Long priceBaseMinor, Integer minMarginBp, Integer maxMarginBp) { }
