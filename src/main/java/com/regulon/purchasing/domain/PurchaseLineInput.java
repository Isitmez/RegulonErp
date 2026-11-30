package com.regulon.purchasing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.id;
import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

/** One line of a purchase order created in one step; {@code unitPriceMinor} null leaves it unpriced. */
public record PurchaseLineInput(long materialId, long quantity, Long unitPriceMinor) {
    public PurchaseLineInput {
        id(materialId); PurchaseValidation.quantity(quantity);
        if (unitPriceMinor != null && (unitPriceMinor < 0 || unitPriceMinor > 1_000_000_000_000_000L)) invalid("Unit price is out of range");
    }
}
