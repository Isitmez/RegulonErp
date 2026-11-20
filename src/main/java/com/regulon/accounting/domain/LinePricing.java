package com.regulon.accounting.domain;

/** Monetary amounts are in TRY minor units (kuruş); rates are in basis points (100 bp = 1%). */
public record LinePricing(
        long lineId,
        long unitPriceMinor,
        int discountBp,
        int vatBp,
        long grossMinor,
        long discountMinor,
        long netMinor,
        long vatMinor,
        long totalMinor,
        String currency) {
}
