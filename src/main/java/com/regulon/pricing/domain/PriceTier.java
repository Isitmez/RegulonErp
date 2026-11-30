package com.regulon.pricing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/** Unit price that applies from {@code minQuantity} pieces upward, in the price list currency. */
public record PriceTier(long minQuantity, long unitPriceMinor) {
    public PriceTier {
        if (minQuantity < 1 || minQuantity > 1_000_000_000L) invalid("Tier quantity must be 1 to 1000000000");
        Money.amount(unitPriceMinor, "Tier price");
    }
}
