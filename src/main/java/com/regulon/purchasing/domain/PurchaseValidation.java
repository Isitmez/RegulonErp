package com.regulon.purchasing.domain;

import static com.regulon.masterdata.domain.MasterDataValidation.invalid;

public final class PurchaseValidation {
    private PurchaseValidation() { }
    public static void quantity(long quantity) {
        if (quantity < 1 || quantity > 1_000_000_000_000L) invalid("Material quantity must be between 1 and 1000000000000 scaled units");
    }
}
