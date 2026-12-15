package com.regulon.pricing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/** How {@code bulkReprice} changes the selected price lists. */
public sealed interface BulkPriceRule {
    /** Sets the quantity-1 price from cost so the most expensive variant reaches the margin; other tiers keep their ratio. */
    record TargetMargin(int marginBp) implements BulkPriceRule {
        public TargetMargin { if (marginBp < 0 || marginBp > 9_500) invalid("Target margin must be 0% to 95%"); }
    }

    /** Multiplies every tier price by (1 + change); the change may be negative. */
    record PercentChange(int changeBp) implements BulkPriceRule {
        public PercentChange {
            if (changeBp < -9_000 || changeBp > 100_000 || changeBp == 0) invalid("Price change must be between -90% and +1000% and not zero");
        }
    }
}
